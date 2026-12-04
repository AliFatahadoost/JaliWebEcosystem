package io.jali.logging;

import io.jali.core.Core;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;
import java.nio.file.Path;

import java.nio.file.StandardOpenOption;

import java.nio.file.attribute.PosixFilePermission;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import java.time.temporal.ChronoUnit;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import java.util.logging.Handler;
import java.util.logging.LogRecord;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.regex.Pattern;


/**
 * ============================================================
 * JALI LOGGING
 * ============================================================
 *
 * Central filesystem-based logging infrastructure.
 *
 * RESPONSIBILITIES:
 *
 * 1. Write structured JSONL logs.
 * 2. Maintain separate application log categories.
 * 3. Rotate logs daily.
 * 4. Remove expired log files.
 * 5. Capture Java Util Logging records.
 * 6. Record request and project context.
 * 7. Redact common sensitive information.
 * 8. Write logs asynchronously.
 * 9. Flush pending logs during shutdown.
 *
 *
 * DIRECTORY STRUCTURE:
 *
 * jali-home/
 *
 *     logs/
 *
 *         system/
 *         dev/
 *         prod/
 *         security/
 *
 *
 * CATEGORIES:
 *
 * SYSTEM:
 * General application and infrastructure events.
 *
 * DEVELOPMENT:
 * Stage environment diagnostics.
 *
 * PRODUCTION:
 * Production environment diagnostics.
 *
 * SECURITY:
 * Authentication, authorization and security events.
 *
 *
 * IMPORTANT:
 *
 * This subsystem is filesystem-based.
 *
 * It does not write to MSSQL.
 *
 * SQL-backed Audit records will be implemented separately.
 *
 *
 * SECURITY:
 *
 * Common credential-related fields are redacted
 * automatically when supplied through structured details.
 *
 * Developers must still avoid placing raw passwords,
 * tokens, database credentials or private keys in log
 * messages or exception messages.
 *
 * ============================================================
 */
public final class Logging implements Core.Subsystem, AutoCloseable {


    // ========================================================
    // CONSTANTS
    // ========================================================

    private static final ObjectMapper JSON =
            new ObjectMapper();

    private static final int DEFAULT_QUEUE_CAPACITY =
            8192;

    private static final int MAX_STRING_LENGTH =
            32768;

    private static final Pattern SENSITIVE_TEXT =
            Pattern.compile(
                    "(?i)(password|passwd|pass|token|secret|"
                    + "authorization|cookie|api[_-]?key)"
                    + "\\s*[:=]\\s*([^\\s,;]+)"
            );


    // ========================================================
    // SECURITY FIELD DETECTION
    // ========================================================

    private static final List<String> SENSITIVE_KEYS =
            List.of(
                    "password",
                    "passwd",
                    "secret",
                    "token",
                    "authorization",
                    "cookie",
                    "credential",
                    "privatekey",
                    "connectionstring",
                    "apikey",
                    "clientsecret"
            );


    // ========================================================
    // CATEGORIES
    // ========================================================

    /**
     * Defines the filesystem destination of a log entry.
     */
    public enum Category {

        SYSTEM("system"),

        DEVELOPMENT("dev"),

        PRODUCTION("prod"),

        SECURITY("security");

        private final String directoryName;


        Category(String directoryName) {

            this.directoryName = directoryName;
        }


        public String directoryName() {

            return directoryName;
        }
    }


    // ========================================================
    // SEVERITY
    // ========================================================

    /**
     * Defines the importance of a log entry.
     */
    public enum Severity {

        DEBUG,

        INFO,

        WARN,

        ERROR

    }


    // ========================================================
    // CONTEXT
    // ========================================================

    /**
     * Optional information attached to log entries.
     *
     * Context helps identify which user, project,
     * artifact and environment generated an event.
     *
     * All fields are optional.
     *
     * Example:
     *
     * Context context = Logging.Context.empty()
     *     .withProject("IFMS")
     *     .withUserId("12")
     *     .withSourceIp("192.168.1.10")
     *     .withCorrelationId(requestId);
     */
    public record Context(

            String projectCode,

            String artifact,

            String userId,

            String sourceIp,

            String environment,

            String correlationId

    ) {


        public static Context empty() {

            return new Context(
                    null,
                    null,
                    null,
                    null,
                    null,
                    null
            );
        }


        public Context withProject(
                String value
        ) {

            return new Context(
                    value,
                    artifact,
                    userId,
                    sourceIp,
                    environment,
                    correlationId
            );
        }


        public Context withArtifact(
                String value
        ) {

            return new Context(
                    projectCode,
                    value,
                    userId,
                    sourceIp,
                    environment,
                    correlationId
            );
        }


        public Context withUserId(
                String value
        ) {

            return new Context(
                    projectCode,
                    artifact,
                    value,
                    sourceIp,
                    environment,
                    correlationId
            );
        }


        public Context withSourceIp(
                String value
        ) {

            return new Context(
                    projectCode,
                    artifact,
                    userId,
                    value,
                    environment,
                    correlationId
            );
        }


        public Context withEnvironment(
                String value
        ) {

            return new Context(
                    projectCode,
                    artifact,
                    userId,
                    sourceIp,
                    value,
                    correlationId
            );
        }


        public Context withCorrelationId(
                String value
        ) {

            return new Context(
                    projectCode,
                    artifact,
                    userId,
                    sourceIp,
                    environment,
                    value
            );
        }
    }


    // ========================================================
    // INTERNAL CONFIGURATION
    // ========================================================

    private final int queueCapacity;

    private final LinkedBlockingQueue<LogEvent> queue;

    private final AtomicBoolean running =
            new AtomicBoolean(false);

    private final AtomicBoolean closing =
            new AtomicBoolean(false);


    // ========================================================
    // FILESYSTEM
    // ========================================================

    private Path homeDirectory;

    private Path logDirectory;


    // ========================================================
    // WRITER THREAD
    // ========================================================

    private Thread writerThread;


    // ========================================================
    // WRITER MANAGEMENT
    // ========================================================

    private final Map<Category, WriterState> writers =
            new EnumMap<>(Category.class);


    // ========================================================
    // LOG RETENTION
    // ========================================================

    private int retentionDays = 30;

    private LocalDate lastCleanupDate;


    // ========================================================
    // DIAGNOSTICS
    // ========================================================

    private volatile String lastWriteError;


    // ========================================================
    // JAVA LOGGING BRIDGE
    // ========================================================

    private JulBridgeHandler julBridge;

    private final AtomicBoolean started =
            new AtomicBoolean(false);


    // ========================================================
    // CONSTRUCTOR
    // ========================================================

    /**
     * Creates the logging subsystem.
     *
     * Default queue capacity: 8192 entries.
     */
    public Logging() {

        this(DEFAULT_QUEUE_CAPACITY);
    }


    /**
     * Creates the logging subsystem with a custom queue size.
     *
     * A bounded queue prevents unlimited memory consumption.
     *
     * If the queue is full, logging callers experience
     * backpressure instead of silently losing entries.
     *
     * @param queueCapacity maximum pending log entries
     */
    public Logging(
            int queueCapacity
    ) {

        if (queueCapacity < 100
                || queueCapacity > 1000000) {

            throw new IllegalArgumentException(
                    "Logging queue capacity must be between 100 and 1000000."
            );
        }

        this.queueCapacity = queueCapacity;

        this.queue =
                new LinkedBlockingQueue<>(queueCapacity);
    }


    // ========================================================
    // SUBSYSTEM STARTUP
    // ========================================================

    /**
     * Initializes the logging subsystem.
     *
     * Reads the home directory and log retention settings
     * from the shared Core instance.
     *
     * Creates all logging directories.
     *
     * Starts the background writer thread.
     *
     * Installs a bridge for java.util.logging.
     */
    @Override
    public synchronized void start(
            Core core
    ) throws Exception {

        if (!started.compareAndSet(false, true)) {

            throw new IllegalStateException(
                    "Logging subsystem has already been started."
            );
        }


        try {

            if (closing.get()) {

                throw new IllegalStateException(
                        "A stopped Logging instance cannot be restarted."
                );
            }


            // ----------------------------------------
            // HOME DIRECTORY
            // ----------------------------------------

            homeDirectory =
                    core.homeDirectory()
                            .toAbsolutePath()
                            .normalize();


            logDirectory =
                    homeDirectory.resolve("logs")
                            .normalize();


            Files.createDirectories(logDirectory);


            // ----------------------------------------
            // RETENTION CONFIGURATION
            // ----------------------------------------

            retentionDays =
                    core.configuration().getSecurityInt(
                            "log.retentionDays",
                            30
                    );


            if (retentionDays < 1
                    || retentionDays > 3650) {

                throw new IllegalArgumentException(
                        "Invalid log retention configuration."
                );
            }


            // ----------------------------------------
            // CATEGORY DIRECTORIES
            // ----------------------------------------

            for (Category category : Category.values()) {

                Path directory =
                        logDirectory.resolve(
                                category.directoryName()
                        );

                Files.createDirectories(directory);

                applyOwnerOnlyPermissions(
                        directory,
                        true
                );
            }


            // ----------------------------------------
            // INITIAL CLEANUP
            // ----------------------------------------

            cleanupExpiredLogs();


            // ----------------------------------------
            // BACKGROUND WRITER
            // ----------------------------------------

            writerThread =
                    new Thread(
                            this::writerLoop,
                            "jali-log-writer"
                    );

            writerThread.setDaemon(false);

            writerThread.start();

            // The writer is ready. Mark the subsystem as running before
            // installing the JUL bridge or emitting the startup event.
            // Both operations can produce log entries through log().
            running.set(true);


            // ----------------------------------------
            // JAVA UTIL LOGGING BRIDGE
            // ----------------------------------------

            installJulBridge();


            log(
                    Severity.INFO,
                    Category.SYSTEM,
                    "logging.started",
                    "Jali logging subsystem initialized.",
                    Context.empty(),
                    Map.of(
                            "retentionDays",
                            retentionDays,
                            "queueCapacity",
                            queueCapacity
                    ),
                    null,
                    null
            );


        } catch (Exception | Error exception) {

            closing.set(true);
            running.set(false);
            removeJulBridge();

            if (writerThread != null) {

                writerThread.interrupt();

                try {
                    writerThread.join(5000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }

            throw exception;
        }
    }


    // ========================================================
    // PUBLIC LOGGING API
    // ========================================================

    /**
     * Writes a DEBUG entry.
     */
    public void debug(
            Category category,
            String event,
            String message
    ) {

        log(
                Severity.DEBUG,
                category,
                event,
                message
        );
    }


    /**
     * Writes an INFO entry.
     */
    public void info(
            Category category,
            String event,
            String message
    ) {

        log(
                Severity.INFO,
                category,
                event,
                message
        );
    }


    /**
     * Writes a WARNING entry.
     */
    public void warning(
            Category category,
            String event,
            String message
    ) {

        log(
                Severity.WARN,
                category,
                event,
                message
        );
    }


    /**
     * Writes an ERROR entry.
     */
    public void error(
            Category category,
            String event,
            String message,
            Throwable exception
    ) {

        log(
                Severity.ERROR,
                category,
                event,
                message,
                Context.empty(),
                Map.of(),
                exception,
                null
        );
    }


    /**
     * Writes a simple log entry.
     *
     * Context, details and exceptions are optional.
     */
    public void log(
            Severity severity,
            Category category,
            String event,
            String message
    ) {

        log(
                severity,
                category,
                event,
                message,
                Context.empty(),
                Map.of(),
                null,
                null
        );
    }


    /**
     * Full logging API.
     *
     * @param severity event severity
     * @param category destination category
     * @param event machine-readable event identifier
     * @param message human-readable description
     * @param context project/user/request information
     * @param details additional structured data
     * @param exception optional exception
     * @param durationMs optional operation duration
     */
    public void log(
            Severity severity,
            Category category,
            String event,
            String message,
            Context context,
            Map<String, ?> details,
            Throwable exception,
            Long durationMs
    ) {

        ensureRunning();


        if (severity == null || category == null) {

            throw new IllegalArgumentException(
                    "Log severity and category are required."
            );
        }


        if (event == null
                || !event.matches("[A-Za-z0-9._-]{1,120}")) {

            throw new IllegalArgumentException(
                    "Invalid log event identifier."
            );
        }


        if (message == null) {

            throw new IllegalArgumentException(
                    "Log message cannot be null."
            );
        }


        if (durationMs != null && durationMs < 0) {

            throw new IllegalArgumentException(
                    "Log duration cannot be negative."
            );
        }


        Instant timestamp =
                Instant.now();


        Context safeContext =
                context == null
                        ? Context.empty()
                        : context;


        Map<String, Object> safeDetails =
                sanitizeDetails(details);


        LogEvent entry =
                new LogEvent(
                        timestamp,
                        severity,
                        category,
                        event,
                        sanitizeText(message),
                        safeContext,
                        safeDetails,
                        exception,
                        durationMs,
                        Thread.currentThread().getName(),
                        false,
                        null
                );


        enqueue(entry);
    }


    // ========================================================
    // CONVENIENCE LOGGING
    // ========================================================

    /**
     * Logs a stage operation.
     */
    public void development(
            Severity severity,
            String event,
            String message,
            Context context,
            Map<String, ?> details
    ) {

        log(
                severity,
                Category.DEVELOPMENT,
                event,
                message,
                context,
                details,
                null,
                null
        );
    }


    /**
     * Logs a production operation.
     */
    public void production(
            Severity severity,
            String event,
            String message,
            Context context,
            Map<String, ?> details
    ) {

        log(
                severity,
                Category.PRODUCTION,
                event,
                message,
                context,
                details,
                null,
                null
        );
    }


    /**
     * Logs a security event.
     */
    public void security(
            Severity severity,
            String event,
            String message,
            Context context,
            Map<String, ?> details
    ) {

        log(
                severity,
                Category.SECURITY,
                event,
                message,
                context,
                details,
                null,
                null
        );
    }


    // ========================================================
    // CORRELATION IDS
    // ========================================================

    /**
     * Generates a random correlation identifier.
     *
     * Correlation IDs allow multiple log records belonging
     * to the same request to be connected.
     */
    public static String newCorrelationId() {

        return UUID.randomUUID().toString();
    }


    // ========================================================
    // LOGGING QUEUE
    // ========================================================

    /**
     * Adds a log event to the asynchronous queue.
     *
     * When the queue is full, this method waits for capacity
     * instead of silently dropping the log.
     *
     * Interrupted callers restore their interrupt status
     * after the event has been accepted.
     */
    private void enqueue(
            LogEvent entry
    ) {

        boolean interrupted = false;


        while (true) {

            try {

                queue.put(entry);

                break;

            } catch (InterruptedException exception) {

                interrupted = true;
            }
        }


        if (interrupted) {

            Thread.currentThread().interrupt();
        }
    }


    // ========================================================
    // WRITER THREAD
    // ========================================================

    /**
     * Background log writer.
     *
     * Responsible for:
     *
     * - Processing queued events.
     * - Writing JSONL entries.
     * - Managing daily file rotation.
     * - Performing periodic retention cleanup.
     * - Flushing pending entries.
     */
    private void writerLoop() {

        try {

            while (true) {

                LogEvent entry;

                try {

                    entry = queue.poll(
                            1,
                            TimeUnit.MINUTES
                    );

                } catch (InterruptedException exception) {

                    if (closing.get()) {

                        break;
                    }

                    continue;
                }


                if (entry == null) {

                    performScheduledMaintenance();

                    continue;
                }


                if (entry.poison) {

                    flushAllWriters();

                    closeAllWriters();

                    if (entry.barrier != null) {

                        entry.barrier.countDown();
                    }

                    break;
                }


                if (entry.barrier != null) {

                    flushAllWriters();

                    entry.barrier.countDown();

                    continue;
                }


                try {

                    writeEntry(entry);

                    lastWriteError = null;

                } catch (Exception exception) {

                    lastWriteError =
                            exception.getClass().getSimpleName()
                            + ": "
                            + sanitizeText(exception.getMessage());

                    System.err.println(
                            "[JALI-LOGGING] Failed to write log entry: "
                            + lastWriteError
                    );
                }


                performScheduledMaintenance();
            }

        } finally {

            flushAllWriters();

            closeAllWriters();
        }
    }


    // ========================================================
    // WRITE ENTRY
    // ========================================================

    /**
     * Converts a log event into structured JSON and writes
     * it to the correct daily file.
     */
    private void writeEntry(
            LogEvent entry
    ) throws IOException {


        LocalDate date =
                LocalDate.ofInstant(
                        entry.timestamp,
                        ZoneOffset.UTC
                );


        BufferedWriter writer =
                getWriter(
                        entry.category,
                        date
                );


        Map<String, Object> json =
                new LinkedHashMap<>();


        // --------------------------------------------
        // BASIC INFORMATION
        // --------------------------------------------

        json.put(
                "timestamp",
                entry.timestamp.toString()
        );

        json.put(
                "severity",
                entry.severity.name()
        );

        json.put(
                "category",
                entry.category.name().toLowerCase()
        );

        json.put(
                "event",
                entry.event
        );

        json.put(
                "message",
                entry.message
        );

        json.put(
                "thread",
                entry.threadName
        );


        // --------------------------------------------
        // CONTEXT
        // --------------------------------------------

        addIfPresent(
                json,
                "project",
                entry.context.projectCode()
        );

        addIfPresent(
                json,
                "artifact",
                entry.context.artifact()
        );

        addIfPresent(
                json,
                "userId",
                entry.context.userId()
        );

        addIfPresent(
                json,
                "sourceIp",
                entry.context.sourceIp()
        );

        addIfPresent(
                json,
                "environment",
                entry.context.environment()
        );

        addIfPresent(
                json,
                "correlationId",
                entry.context.correlationId()
        );


        // --------------------------------------------
        // DURATION
        // --------------------------------------------

        if (entry.durationMs != null) {

            json.put(
                    "durationMs",
                    entry.durationMs
            );
        }


        // --------------------------------------------
        // DETAILS
        // --------------------------------------------

        if (!entry.details.isEmpty()) {

            json.put(
                    "details",
                    entry.details
            );
        }


        // --------------------------------------------
        // EXCEPTION
        // --------------------------------------------

        if (entry.exception != null) {

            json.put(
                    "exception",
                    serializeException(entry.exception)
            );
        }


        // --------------------------------------------
        // JSONL OUTPUT
        // --------------------------------------------

        String line =
                JSON.writeValueAsString(json);


        writer.write(line);

        writer.newLine();

        writer.flush();
    }


    // ========================================================
    // WRITER MANAGEMENT
    // ========================================================

    /**
     * Returns the active writer for a category and date.
     *
     * When the UTC date changes, the previous file is closed
     * and a new daily file is opened.
     */
    private BufferedWriter getWriter(
            Category category,
            LocalDate date
    ) throws IOException {

        WriterState current =
                writers.get(category);


        if (current != null
                && current.date.equals(date)) {

            return current.writer;
        }


        // --------------------------------------------
        // CLOSE PREVIOUS FILE
        // --------------------------------------------

        if (current != null) {

            closeWriter(current);
        }


        // --------------------------------------------
        // CREATE DESTINATION
        // --------------------------------------------

        Path directory =
                logDirectory.resolve(
                        category.directoryName()
                );


        Files.createDirectories(directory);


        Path destination =
                directory.resolve(
                        date + ".jsonl"
                ).normalize();


        if (!destination.startsWith(logDirectory)) {

            throw new IOException(
                    "Invalid logging destination."
            );
        }


        // --------------------------------------------
        // OPEN FILE
        // --------------------------------------------

        BufferedWriter writer =
                Files.newBufferedWriter(
                        destination,
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE,
                        StandardOpenOption.APPEND
                );


        applyOwnerOnlyPermissions(
                destination,
                false
        );


        WriterState state =
                new WriterState(
                        date,
                        destination,
                        writer
                );


        writers.put(
                category,
                state
        );


        return writer;
    }


    // ========================================================
    // WRITER FLUSHING
    // ========================================================

    private void flushAllWriters() {

        for (WriterState state : writers.values()) {

            try {

                state.writer.flush();

            } catch (IOException exception) {

                lastWriteError =
                        "Unable to flush " + state.path;
            }
        }
    }


    // ========================================================
    // WRITER CLOSING
    // ========================================================

    private void closeAllWriters() {

        for (WriterState state : writers.values()) {

            closeWriter(state);
        }


        writers.clear();
    }


    private void closeWriter(
            WriterState state
    ) {

        try {

            state.writer.flush();

            state.writer.close();

        } catch (IOException exception) {

            lastWriteError =
                    "Unable to close log file: " + state.path;
        }
    }


    // ========================================================
    // FLUSH API
    // ========================================================

    /**
     * Waits until previously queued log entries have
     * been written and all current writers have been flushed.
     *
     * @param timeoutSeconds maximum wait
     *
     * @return true when flushing succeeds
     */
    public boolean flush(
            long timeoutSeconds
    ) throws InterruptedException {

        if (!running.get() || closing.get()) {

            return false;
        }


        CountDownLatch barrier =
                new CountDownLatch(1);


        enqueue(
                new LogEvent(
                        Instant.now(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        false,
                        barrier
                )
        );


        return barrier.await(
                timeoutSeconds,
                TimeUnit.SECONDS
        );
    }


    // ========================================================
    // RETENTION MANAGEMENT
    // ========================================================

    /**
     * Performs scheduled log retention cleanup.
     *
     * Cleanup runs once per UTC day and during startup.
     */
    private void performScheduledMaintenance() {

        LocalDate today =
                LocalDate.now(ZoneOffset.UTC);


        if (today.equals(lastCleanupDate)) {

            return;
        }


        try {

            cleanupExpiredLogs();

            lastCleanupDate = today;

        } catch (IOException exception) {

            lastWriteError =
                    "Log retention cleanup failed: "
                    + sanitizeText(exception.getMessage());

            System.err.println(
                    "[JALI-LOGGING] "
                    + lastWriteError
            );
        }
    }


    /**
     * Deletes expired daily log files.
     *
     * Only files matching yyyy-MM-dd.jsonl are considered.
     *
     * Files outside category directories are never touched.
     */
    public synchronized void cleanupExpiredLogs()
            throws IOException {

        if (logDirectory == null) {

            return;
        }


        Instant cutoff =
                Instant.now().minus(
                        retentionDays,
                        ChronoUnit.DAYS
                );


        for (Category category : Category.values()) {

            Path directory =
                    logDirectory.resolve(
                            category.directoryName()
                    );


            if (!Files.isDirectory(directory)) {

                continue;
            }


            try (
                    var files = Files.list(directory)
            ) {

                List<Path> candidates =
                        files.toList();


                for (Path file : candidates) {

                    String filename =
                            file.getFileName().toString();


                    if (!filename.matches(
                            "\\d{4}-\\d{2}-\\d{2}\\.jsonl"
                    )) {

                        continue;
                    }


                    if (!Files.isRegularFile(file)) {

                        continue;
                    }


                    Instant modified =
                            Files.getLastModifiedTime(file)
                                    .toInstant();


                    if (modified.isBefore(cutoff)) {

                        Files.deleteIfExists(file);
                    }
                }
            }
        }
    }


    // ========================================================
    // JAVA UTIL LOGGING BRIDGE
    // ========================================================

    /**
     * Installs a bridge that forwards java.util.logging
     * messages into Jali's structured logging system.
     *
     * This allows existing Java classes to keep using
     * java.util.logging while Jali centralizes their output.
     */
    private void installJulBridge() {

        java.util.logging.Logger root =
                java.util.logging.Logger.getLogger("");


        julBridge =
                new JulBridgeHandler(this);


        root.addHandler(julBridge);
    }


    /**
     * Removes the Java logging bridge.
     */
    private void removeJulBridge() {

        if (julBridge == null) {

            return;
        }


        java.util.logging.Logger root =
                java.util.logging.Logger.getLogger("");


        root.removeHandler(julBridge);


        julBridge.close();

        julBridge = null;
    }


    /**
     * Maps Java logging levels to Jali severities.
     */
    private static Severity mapSeverity(
            java.util.logging.Level level
    ) {

        if (level.intValue()
                >= java.util.logging.Level.SEVERE.intValue()) {

            return Severity.ERROR;
        }


        if (level.intValue()
                >= java.util.logging.Level.WARNING.intValue()) {

            return Severity.WARN;
        }


        if (level.intValue()
                >= java.util.logging.Level.INFO.intValue()) {

            return Severity.INFO;
        }


        return Severity.DEBUG;
    }


    // ========================================================
    // JAVA LOGGING HANDLER
    // ========================================================

    private static final class JulBridgeHandler
            extends Handler {


        private final Logging logging;


        private JulBridgeHandler(
                Logging logging
        ) {

            this.logging = logging;

            setLevel(java.util.logging.Level.ALL);
        }


        @Override
        public void publish(
                LogRecord record
        ) {

            if (record == null || !isLoggable(record)) {

                return;
            }


            try {

                String loggerName =
                        record.getLoggerName() == null
                                ? "unknown"
                                : record.getLoggerName();


                String message =
                        record.getMessage() == null
                                ? ""
                                : record.getMessage();


                logging.log(
                        mapSeverity(record.getLevel()),
                        Category.SYSTEM,
                        "java.logging",
                        message,
                        Context.empty(),
                        Map.of(
                                "logger",
                                loggerName,
                                "sourceClass",
                                record.getSourceClassName() == null
                                        ? ""
                                        : record.getSourceClassName(),
                                "sourceMethod",
                                record.getSourceMethodName() == null
                                        ? ""
                                        : record.getSourceMethodName()
                        ),
                        record.getThrown(),
                        null
                );

            } catch (IllegalStateException ignored) {

                // Logging may already be shutting down.

            } catch (RuntimeException exception) {

                System.err.println(
                        "[JALI-LOGGING] Java logging bridge failed."
                );
            }
        }


        @Override
        public void flush() {

            try {

                logging.flush(5);

            } catch (InterruptedException exception) {

                Thread.currentThread().interrupt();
            }
        }


        @Override
        public void close() {

            // The bridge does not own the Logging subsystem.
        }
    }


    // ========================================================
    // EXCEPTION SERIALIZATION
    // ========================================================

    /**
     * Converts exception information into a structured object.
     *
     * Stack traces are truncated to avoid excessively large
     * log entries.
     */
    private static Map<String, Object> serializeException(
            Throwable exception
    ) {

        Map<String, Object> result =
                new LinkedHashMap<>();


        result.put(
                "type",
                exception.getClass().getName()
        );


        if (exception.getMessage() != null) {

            result.put(
                    "message",
                    sanitizeText(exception.getMessage())
            );
        }


        StringWriter stringWriter =
                new StringWriter();


        PrintWriter printWriter =
                new PrintWriter(stringWriter);


        exception.printStackTrace(printWriter);

        printWriter.flush();


        String stackTrace =
                sanitizeText(
                        stringWriter.toString()
                );


        if (stackTrace.length() > MAX_STRING_LENGTH) {

            stackTrace =
                    stackTrace.substring(
                            0,
                            MAX_STRING_LENGTH
                    );
        }


        result.put(
                "stackTrace",
                stackTrace
        );


        return result;
    }


    // ========================================================
    // DETAIL SANITIZATION
    // ========================================================

    /**
     * Sanitizes structured details before JSON serialization.
     *
     * Nested maps and collections are supported.
     *
     * Fields with sensitive names are replaced with
     * [REDACTED].
     */
    private static Map<String, Object> sanitizeDetails(
            Map<String, ?> details
    ) {

        if (details == null || details.isEmpty()) {

            return Map.of();
        }


        Map<String, Object> result =
                new LinkedHashMap<>();


        for (Map.Entry<String, ?> entry : details.entrySet()) {

            String key =
                    entry.getKey();


            if (key == null) {

                continue;
            }


            if (isSensitiveKey(key)) {

                result.put(
                        key,
                        "[REDACTED]"
                );

            } else {

                result.put(
                        key,
                        sanitizeValue(entry.getValue())
                );
            }
        }


        return result;
    }


    /**
     * Recursively sanitizes supported values.
     */
    private static Object sanitizeValue(
            Object value
    ) {

        if (value == null) {

            return null;
        }


        if (value instanceof String text) {

            return sanitizeText(text);
        }


        if (value instanceof Number
                || value instanceof Boolean) {

            return value;
        }


        if (value instanceof Map<?, ?> map) {

            Map<String, Object> result =
                    new LinkedHashMap<>();


            for (Map.Entry<?, ?> entry : map.entrySet()) {

                String key =
                        String.valueOf(entry.getKey());


                if (isSensitiveKey(key)) {

                    result.put(
                            key,
                            "[REDACTED]"
                    );

                } else {

                    result.put(
                            key,
                            sanitizeValue(entry.getValue())
                    );
                }
            }


            return result;
        }


        if (value instanceof Iterable<?> iterable) {

            List<Object> result =
                    new ArrayList<>();


            for (Object element : iterable) {

                result.add(
                        sanitizeValue(element)
                );
            }


            return result;
        }


        return sanitizeText(
                String.valueOf(value)
        );
    }


    /**
     * Checks whether a property name contains
     * a sensitive keyword.
     */
    private static boolean isSensitiveKey(
            String key
    ) {

        String normalized =
                key.replace("_", "")
                        .replace("-", "")
                        .toLowerCase();


        for (String sensitive : SENSITIVE_KEYS) {

            if (normalized.contains(sensitive)) {

                return true;
            }
        }


        return false;
    }


    /**
     * Removes common credential assignments from free text.
     *
     * This is a supplementary safeguard, not a guarantee
     * against logging arbitrary secrets.
     */
    private static String sanitizeText(
            String text
    ) {

        if (text == null) {

            return "";
        }


        String sanitized =
                SENSITIVE_TEXT.matcher(text)
                        .replaceAll("$1=[REDACTED]");


        if (sanitized.length() > MAX_STRING_LENGTH) {

            sanitized =
                    sanitized.substring(
                            0,
                            MAX_STRING_LENGTH
                    );
        }


        return sanitized;
    }


    // ========================================================
    // JSON HELPERS
    // ========================================================

    private static void addIfPresent(
            Map<String, Object> target,
            String key,
            String value
    ) {

        if (value != null && !value.isBlank()) {

            target.put(
                    key,
                    sanitizeText(value)
            );
        }
    }


    // ========================================================
    // FILE PERMISSIONS
    // ========================================================

    /**
     * Attempts to restrict log directory and file access.
     *
     * Directory permissions:
     * Owner read/write/execute.
     *
     * File permissions:
     * Owner read/write.
     */
    private static void applyOwnerOnlyPermissions(
            Path path,
            boolean directory
    ) {

        try {

            Set<PosixFilePermission> permissions =
                    directory

                    ? EnumSet.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_EXECUTE
                    )

                    : EnumSet.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE
                    );


            Files.setPosixFilePermissions(
                    path,
                    permissions
            );

        } catch (UnsupportedOperationException
                | IOException ignored) {

            // POSIX permissions may not be supported.
        }
    }


    // ========================================================
    // DIAGNOSTICS API
    // ========================================================

    /**
     * Returns whether the logging subsystem is running.
     */
    public boolean isRunning() {

        return running.get()
                && !closing.get();
    }


    /**
     * Returns whether the last attempted write succeeded.
     */
    public boolean isHealthy() {

        return isRunning()
                && lastWriteError == null;
    }


    /**
     * Returns the number of pending log events.
     */
    public int getQueueSize() {

        return queue.size();
    }


    /**
     * Returns the configured maximum queue capacity.
     */
    public int getQueueCapacity() {

        return queueCapacity;
    }


    /**
     * Returns the most recent writing error, if any.
     */
    public String getLastWriteError() {

        return lastWriteError;
    }


    /**
     * Returns the logging directory.
     */
    public Path getLogDirectory() {

        return logDirectory;
    }


    /**
     * Returns the configured retention period.
     */
    public int getRetentionDays() {

        return retentionDays;
    }


    // ========================================================
    // STATE VALIDATION
    // ========================================================

    private void ensureRunning() {

        if (!running.get() || closing.get()) {

            throw new IllegalStateException(
                    "Logging subsystem is not running."
            );
        }
    }


    // ========================================================
    // SHUTDOWN
    // ========================================================

    /**
     * Stops the logging subsystem.
     *
     * Shutdown procedure:
     *
     * 1. Remove the Java logging bridge.
     * 2. Stop accepting new log events.
     * 3. Place a shutdown marker into the queue.
     * 4. Process all previously queued entries.
     * 5. Flush and close open files.
     * 6. Terminate the writer thread.
     */
    @Override
    public synchronized void stop() {

        close();
    }


    /**
     * Closes the logging subsystem.
     *
     * Pending log entries are processed before shutdown.
     */
    @Override
    public synchronized void close() {

        if (!closing.compareAndSet(false, true)) {

            return;
        }


        removeJulBridge();


        if (!running.get()) {

            return;
        }


        // --------------------------------------------
        // SHUTDOWN MARKER
        // --------------------------------------------

        CountDownLatch shutdownBarrier =
                new CountDownLatch(1);


        LogEvent shutdownEvent =
                new LogEvent(
                        Instant.now(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        true,
                        shutdownBarrier
                );


        // Wait for queue capacity without losing the marker.

        boolean interrupted = false;


        while (true) {

            try {

                queue.put(shutdownEvent);

                break;

            } catch (InterruptedException exception) {

                interrupted = true;
            }
        }


        // --------------------------------------------
        // WAIT FOR WRITER
        // --------------------------------------------

        try {

            boolean completed =
                    shutdownBarrier.await(
                            15,
                            TimeUnit.SECONDS
                    );


            if (!completed) {

                System.err.println(
                        "[JALI-LOGGING] Shutdown flush timed out."
                );
            }


            if (writerThread != null) {

                writerThread.join(5000);
            }


        } catch (InterruptedException exception) {

            interrupted = true;
        }


        if (writerThread != null
                && writerThread.isAlive()) {

            writerThread.interrupt();
        }


        running.set(false);


        if (interrupted) {

            Thread.currentThread().interrupt();
        }
    }


    // ========================================================
    // INTERNAL LOG EVENT
    // ========================================================

    private record LogEvent(

            Instant timestamp,

            Severity severity,

            Category category,

            String event,

            String message,

            Context context,

            Map<String, Object> details,

            Throwable exception,

            Long durationMs,

            String threadName,

            boolean poison,

            CountDownLatch barrier

    ) {}


    // ========================================================
    // INTERNAL WRITER STATE
    // ========================================================

    private record WriterState(

            LocalDate date,

            Path path,

            BufferedWriter writer

    ) {}


}