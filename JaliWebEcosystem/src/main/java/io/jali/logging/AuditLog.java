package io.jali.logging;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.http.HTTP;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AuditLog
 *
 * Central audit event recording service for Jali.
 *
 * Responsibilities:
 *
 * 1. Record administrative actions.
 * 2. Record authentication and authorization events.
 * 3. Record project lifecycle operations.
 * 4. Record version-control operations.
 * 5. Record security-related events.
 * 6. Record successful and failed operations.
 * 7. Provide filtered audit history queries.
 * 8. Prevent sensitive information from being stored in event details.
 *
 * Architecture:
 *
 * Audit events are submitted to a bounded in-memory queue.
 * A dedicated worker thread persists them asynchronously into SQL Server.
 *
 * This prevents normal application requests from waiting for audit
 * database writes.
 *
 * The queue is bounded to prevent unlimited memory consumption.
 * Events are retried a limited number of times when a database write fails.
 *
 * IMPORTANT:
 *
 * This class expects the following table:
 *
 * [Audit].[Events]
 *
 * Expected columns:
 *
 * EventId       BIGINT IDENTITY PRIMARY KEY
 * EventTime     DATETIME2(3)
 * Severity      NVARCHAR(16)
 * Category      NVARCHAR(40)
 * Action        NVARCHAR(120)
 * ActorId       INT NULL
 * ActorName     NVARCHAR(120) NULL
 * ProjectCode   NVARCHAR(31) NULL
 * ResourceType  NVARCHAR(40) NULL
 * ResourceId    NVARCHAR(200) NULL
 * Outcome       NVARCHAR(20)
 * ClientIp      NVARCHAR(45) NULL
 * CorrelationId NVARCHAR(64) NULL
 * DetailsJson   NVARCHAR(MAX)
 *
 * The database migration for this table must be applied before this
 * subsystem is enabled.
 *
 * Audit data is separate from application diagnostic logs.
 * Audit records describe who performed an operation and what happened.
 */
public final class AuditLog implements Core.Subsystem {

    /*
     * ------------------------------------------------------------
     * Dependencies
     * ------------------------------------------------------------
     */

    private final Database database;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /*
     * ------------------------------------------------------------
     * Queue configuration
     * ------------------------------------------------------------
     */

    private static final int QUEUE_CAPACITY = 10000;

    private static final int MAX_WRITE_ATTEMPTS = 3;

    private static final int MAX_DETAILS_LENGTH = 16000;

    private static final int MAX_QUERY_LIMIT = 1000;

    private static final long SHUTDOWN_WAIT_MILLISECONDS = 5000;
    private static final String REQUEST_CORRELATION = "jali.audit.correlationId";

    private final LinkedBlockingQueue<QueuedEvent> eventQueue =
            new LinkedBlockingQueue<>(QUEUE_CAPACITY);

    /*
     * ------------------------------------------------------------
     * Runtime state
     * ------------------------------------------------------------
     */

    private final AtomicBoolean running = new AtomicBoolean(false);

    private final AtomicBoolean acceptingEvents =
            new AtomicBoolean(false);

    private final AtomicLong droppedEvents = new AtomicLong(0);

    private final AtomicLong failedWrites = new AtomicLong(0);

    private final AtomicLong successfullyWritten = new AtomicLong(0);

    private volatile Thread workerThread;

    /*
     * ------------------------------------------------------------
     * Constructor
     * ------------------------------------------------------------
     */

    /**
     * Creates the audit service.
     *
     * @param database initialized SQL Server database service
     */
    public AuditLog(Database database) {

        this.database = Objects.requireNonNull(
                database,
                "Database service cannot be null."
        );
    }

    /*
     * ------------------------------------------------------------
     * Core lifecycle
     * ------------------------------------------------------------
     */

    /**
     * Starts the asynchronous audit worker.
     *
     * No database query is performed during startup. This allows the
     * subsystem to start without immediately depending on the audit
     * migration having completed.
     */
    @Override
    public synchronized void start(Core core) {

        if (!running.compareAndSet(false, true)) {
            return;
        }

        acceptingEvents.set(true);

        workerThread = new Thread(
                this::processQueue,
                "Jali-Audit-Worker"
        );

        workerThread.setDaemon(true);
        workerThread.start();
    }

    /**
     * Stops accepting new audit events and allows the worker to drain
     * the remaining queue.
     *
     * The worker is given a limited time to finish pending writes.
     */
    @Override
    public synchronized void stop() {

        acceptingEvents.set(false);
        running.set(false);

        Thread worker = workerThread;

        if (worker == null) {
            return;
        }

        worker.interrupt();

        try {

            worker.join(SHUTDOWN_WAIT_MILLISECONDS);

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();
        }

        workerThread = null;
    }

    /**
     * Indicates whether the audit service is running.
     */
    public boolean isRunning() {

        return running.get();
    }

    /**
     * Indicates whether the service is currently accepting new events.
     */
    public boolean isAcceptingEvents() {

        return acceptingEvents.get();
    }

    /*
     * ------------------------------------------------------------
     * Event recording
     * ------------------------------------------------------------
     */

    /**
     * Submits an audit event to the asynchronous queue.
     *
     * This method does not wait for SQL Server.
     *
     * @param event audit event
     * @return true when accepted into the queue
     */
    public boolean record(AuditEvent event) {

        if (event == null || !acceptingEvents.get()) {
            return false;
        }

        QueuedEvent queuedEvent = new QueuedEvent(event, 1);

        boolean accepted = eventQueue.offer(queuedEvent);

        if (!accepted) {
            droppedEvents.incrementAndGet();
        }

        return accepted;
    }

    /** Shares one server-generated identifier among audit events recorded for a request. */
    public static String correlationId(HTTP.Request request) {
        if (request == null) return UUID.randomUUID().toString();
        String correlation = request.attribute(REQUEST_CORRELATION, String.class);
        if (correlation == null) {
            correlation = UUID.randomUUID().toString();
            request.setAttribute(REQUEST_CORRELATION, correlation);
        }
        return correlation;
    }

    /**
     * Creates and submits an audit event.
     *
     * This overload is convenient for services that already know the
     * actor and resource information.
     *
     * @param severity event severity
     * @param category event category
     * @param action operation name
     * @param actorId database user ID, or null for system operations
     * @param actorName actor display name
     * @param projectCode associated project code
     * @param resourceType affected resource type
     * @param resourceId affected resource identifier
     * @param outcome operation outcome
     * @param clientIp request IP address
     * @param correlationId request correlation identifier
     * @param details additional event information
     * @return true when accepted into the queue
     */
    public boolean record(
            Severity severity,
            String category,
            String action,
            Integer actorId,
            String actorName,
            String projectCode,
            String resourceType,
            String resourceId,
            String outcome,
            String clientIp,
            String correlationId,
            Map<String, Object> details
    ) {

        AuditEvent event = new AuditEvent(
                Instant.now(),
                severity,
                category,
                action,
                actorId,
                actorName,
                projectCode,
                resourceType,
                resourceId,
                outcome,
                clientIp,
                correlationId,
                details
        );

        return record(event);
    }

    /**
     * Records an informational system event.
     */
    public boolean recordSystem(
            String category,
            String action,
            String outcome,
            Map<String, Object> details
    ) {

        return record(
                Severity.INFO,
                category,
                action,
                null,
                "SYSTEM",
                null,
                null,
                null,
                outcome,
                null,
                null,
                details
        );
    }

    /**
     * Records a security event.
     */
    public boolean recordSecurity(
            Severity severity,
            String action,
            Integer actorId,
            String actorName,
            String clientIp,
            String outcome,
            Map<String, Object> details
    ) {

        return record(
                severity,
                "SECURITY",
                action,
                actorId,
                actorName,
                null,
                null,
                null,
                outcome,
                clientIp,
                null,
                details
        );
    }

    /**
     * Records a project-related event.
     */
    public boolean recordProject(
            Severity severity,
            String action,
            Integer actorId,
            String actorName,
            String projectCode,
            String outcome,
            Map<String, Object> details
    ) {

        return record(
                severity,
                "PROJECT",
                action,
                actorId,
                actorName,
                projectCode,
                "PROJECT",
                projectCode,
                outcome,
                null,
                null,
                details
        );
    }

    /**
     * Records a version-control event.
     */
    public boolean recordVersionControl(
            String action,
            Integer actorId,
            String actorName,
            String projectCode,
            String resourceType,
            String resourceId,
            String outcome,
            Map<String, Object> details
    ) {

        return record(
                Severity.INFO,
                "VERSION_CONTROL",
                action,
                actorId,
                actorName,
                projectCode,
                resourceType,
                resourceId,
                outcome,
                null,
                null,
                details
        );
    }

    /*
     * ------------------------------------------------------------
     * Asynchronous worker
     * ------------------------------------------------------------
     */

    /**
     * Consumes pending events and writes them into SQL Server.
     *
     * Failed events receive a limited number of retries.
     */
    private void processQueue() {

        while (running.get() || !eventQueue.isEmpty()) {

            QueuedEvent queuedEvent;

            try {

                queuedEvent = eventQueue.poll(
                        500,
                        TimeUnit.MILLISECONDS
                );

            } catch (InterruptedException exception) {

                if (!running.get() && eventQueue.isEmpty()) {
                    break;
                }

                continue;
            }

            if (queuedEvent == null) {
                continue;
            }

            try {

                persistEvent(queuedEvent.event());

                successfullyWritten.incrementAndGet();

            } catch (Exception exception) {

                failedWrites.incrementAndGet();

                retryOrDiscard(queuedEvent);
            }
        }
    }

    /**
     * Requeues an event when a database write fails.
     *
     * Events are discarded after the maximum number of attempts.
     */
    private void retryOrDiscard(QueuedEvent failedEvent) {

        if (failedEvent.attempt() >= MAX_WRITE_ATTEMPTS) {
            droppedEvents.incrementAndGet();
            return;
        }

        QueuedEvent retry = new QueuedEvent(
                failedEvent.event(),
                failedEvent.attempt() + 1
        );

        /*
         * During shutdown, do not create an endless retry cycle.
         */
        if (!running.get()) {
            droppedEvents.incrementAndGet();
            return;
        }

        try {

            Thread.sleep(250L * failedEvent.attempt());

        } catch (InterruptedException exception) {

            if (!running.get()) {
                droppedEvents.incrementAndGet();
                Thread.currentThread().interrupt();
                return;
            }
        }

        if (!eventQueue.offer(retry)) {
            droppedEvents.incrementAndGet();
        }
    }

    /**
     * Persists one audit event into SQL Server.
     */
    private void persistEvent(AuditEvent event) {

        String detailsJson = serializeDetails(event.details());

        database.updateSystem(
                """
                INSERT INTO [Audit].[Events]
                (
                    EventTime,
                    Severity,
                    Category,
                    Action,
                    ActorId,
                    ActorName,
                    ProjectCode,
                    ResourceType,
                    ResourceId,
                    Outcome,
                    ClientIp,
                    CorrelationId,
                    DetailsJson
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                Timestamp.from(event.occurredAt()),
                event.severity().name(),
                event.category(),
                event.action(),
                event.actorId(),
                event.actorName(),
                event.projectCode(),
                event.resourceType(),
                event.resourceId(),
                event.outcome(),
                event.clientIp(),
                event.correlationId(),
                detailsJson
        );
    }

    /*
     * ------------------------------------------------------------
     * Sensitive-data protection
     * ------------------------------------------------------------
     */

    /**
     * Serializes event details after removing sensitive fields.
     */
    private String serializeDetails(Map<String, Object> details) {

        if (details == null || details.isEmpty()) {
            return "{}";
        }

        try {

            Map<String, Object> sanitized =
                    sanitizeMap(details, 0);

            String json = objectMapper.writeValueAsString(sanitized);

            if (json.length() > MAX_DETAILS_LENGTH) {

                return objectMapper.writeValueAsString(
                        Map.of(
                                "truncated", true,
                                "originalLength", json.length()
                        )
                );
            }

            return json;

        } catch (Exception exception) {

            /*
             * An audit event must not crash the worker because an
             * optional details object could not be serialized.
             */
            return "{\"serializationError\":true}";
        }
    }

    /**
     * Sanitizes a map recursively.
     *
     * Known secret fields are replaced with a redaction marker.
     */
    private Map<String, Object> sanitizeMap(
            Map<?, ?> source,
            int depth
    ) {

        Map<String, Object> result = new LinkedHashMap<>();

        if (source == null || depth > 5) {
            return result;
        }

        for (Map.Entry<?, ?> entry : source.entrySet()) {

            String key = Objects.toString(entry.getKey(), "unknown");

            if (isSensitiveKey(key)) {

                result.put(key, "[REDACTED]");
                continue;
            }

            result.put(
                    key,
                    sanitizeValue(entry.getValue(), depth + 1)
            );
        }

        return result;
    }

    /**
     * Sanitizes values that may contain nested objects or collections.
     */
    private Object sanitizeValue(Object value, int depth) {

        if (value == null) {
            return null;
        }

        if (depth > 5) {
            return "[MAX_DEPTH]";
        }

        if (value instanceof String string) {
            return limit(string, 4000);
        }

        if (value instanceof Number
                || value instanceof Boolean) {

            return value;
        }

        if (value instanceof Map<?, ?> map) {
            return sanitizeMap(map, depth);
        }

        if (value instanceof Collection<?> collection) {

            List<Object> result = new ArrayList<>();

            int count = 0;

            for (Object item : collection) {

                if (count++ >= 100) {
                    result.add("[COLLECTION_TRUNCATED]");
                    break;
                }

                result.add(sanitizeValue(item, depth + 1));
            }

            return result;
        }

        if (value.getClass().isArray()) {

            return "[ARRAY]";
        }

        return limit(value.toString(), 4000);
    }

    /**
     * Determines whether a detail key may contain sensitive information.
     */
    private boolean isSensitiveKey(String key) {

        if (key == null) {
            return false;
        }

        String normalized = key
                .replace("_", "")
                .replace("-", "")
                .toLowerCase(Locale.ROOT);

        return normalized.contains("password")
                || normalized.contains("passwd")
                || normalized.contains("token")
                || normalized.contains("secret")
                || normalized.contains("authorization")
                || normalized.contains("cookie")
                || normalized.contains("credential")
                || normalized.contains("privatekey")
                || normalized.contains("apikey")
                || normalized.contains("recoverycode")
                || normalized.contains("mfacode")
                || normalized.contains("totp")
                || normalized.contains("otpauth")
                || normalized.contains("sessionid")
                || normalized.contains("challengeid")
                || normalized.contains("stepupproof")
                || normalized.contains("verifier")
                || normalized.contains("connectionstring")
                || normalized.contains("jdbcurl")
                || normalized.equals("seed")
                || normalized.equals("otp");
    }

    /*
     * ------------------------------------------------------------
     * Audit history queries
     * ------------------------------------------------------------
     */

    /**
     * Searches audit history using optional filters.
     *
     * All filter values are passed as SQL parameters. No user-provided
     * filter value is concatenated into executable SQL.
     *
     * @param filter search criteria
     * @return matching audit records, newest first
     */
    public List<AuditRecord> search(AuditFilter filter) {

        Objects.requireNonNull(
                filter,
                "Audit filter cannot be null."
        );

        StringBuilder sql = new StringBuilder(
                """
                SELECT
                    EventId,
                    EventTime,
                    Severity,
                    Category,
                    Action,
                    ActorId,
                    ActorName,
                    ProjectCode,
                    ResourceType,
                    ResourceId,
                    Outcome,
                    ClientIp,
                    CorrelationId,
                    DetailsJson
                FROM [Audit].[Events]
                WHERE 1 = 1
                """
        );

        List<Object> parameters = new ArrayList<>();

        if (filter.after() != null) {

            sql.append(" AND EventTime >= ?");

            parameters.add(
                    Timestamp.from(filter.after())
            );
        }

        if (filter.before() != null) {

            sql.append(" AND EventTime <= ?");

            parameters.add(
                    Timestamp.from(filter.before())
            );
        }

        if (filter.severity() != null) {

            sql.append(" AND Severity = ?");

            parameters.add(filter.severity().name());
        }

        if (filter.category() != null) {

            sql.append(" AND Category = ?");

            parameters.add(filter.category());
        }

        if (filter.action() != null) {

            sql.append(" AND Action = ?");

            parameters.add(filter.action());
        }

        if (filter.actorId() != null) {

            sql.append(" AND ActorId = ?");

            parameters.add(filter.actorId());
        }

        if (filter.projectCode() != null) {

            sql.append(" AND ProjectCode = ?");

            parameters.add(filter.projectCode());
        }

        if (filter.outcome() != null) {

            sql.append(" AND Outcome = ?");

            parameters.add(filter.outcome());
        }

        sql.append(
                """
                ORDER BY EventTime DESC, EventId DESC
                """
        );

        List<Map<String, Object>> rows =
                database.querySystem(
                        filter.limit(),
                        sql.toString(),
                        parameters.toArray()
                );

        List<AuditRecord> result = new ArrayList<>();

        for (Map<String, Object> row : rows) {
            result.add(mapAuditRecord(row));
        }

        return Collections.unmodifiableList(result);
    }

    /**
     * Returns recent audit events.
     */
    public List<AuditRecord> getRecentEvents(int limit) {

        return search(
                AuditFilter.recent(limit)
        );
    }

    /**
     * Returns audit events associated with a project.
     */
    public List<AuditRecord> getProjectEvents(
            String projectCode,
            int limit
    ) {

        if (projectCode == null || projectCode.isBlank()) {

            throw new IllegalArgumentException(
                    "Project code cannot be empty."
            );
        }

        return search(
                new AuditFilter(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        projectCode.trim().toUpperCase(),
                        null,
                        limit
                )
        );
    }

    /**
     * Returns security-related events.
     */
    public List<AuditRecord> getSecurityEvents(int limit) {

        return search(
                new AuditFilter(
                        null,
                        null,
                        null,
                        "SECURITY",
                        null,
                        null,
                        null,
                        null,
                        limit
                )
        );
    }

    /** Reads only public audit metadata. Large details and client IPs stay in the database. */
    List<SecurityEvent> securityPage(Instant since, Long beforeEventId, String category,
                                    String outcome, String searchTerm, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT TOP (?) EventId, EventTime, Severity, Category, Action, ActorId, ActorName,
                        ProjectCode, ResourceType, ResourceId, Outcome, CorrelationId
                FROM [Audit].[Events]
                WHERE EventTime >= ? AND (Category = N'SECURITY' OR
                    (Category = N'DEPLOYMENT' AND Action IN
                        (N'PRODUCTION_ARTIFACT_PROMOTED', N'PRODUCTION_STAGE_SET_PROMOTED')))
                """);
        List<Object> parameters = new ArrayList<>();
        parameters.add(limit);
        parameters.add(Timestamp.from(since));
        if (beforeEventId != null) {
            sql.append(" AND EventId < ?");
            parameters.add(beforeEventId);
        }
        if (category != null) {
            sql.append(" AND Category = ?");
            parameters.add(category);
        }
        if (outcome != null) {
            sql.append(" AND Outcome = ?");
            parameters.add(outcome);
        }
        if (searchTerm != null) {
            sql.append("""
                     AND (CHARINDEX(?, Action) > 0 OR CHARINDEX(?, ActorName) > 0
                        OR CHARINDEX(?, ProjectCode) > 0 OR CHARINDEX(?, ResourceId) > 0
                        OR CorrelationId = ?)
                    """);
            for (int i = 0; i < 5; i++) parameters.add(searchTerm);
        }
        sql.append(" ORDER BY EventId DESC");
        return database.querySystem(limit, sql.toString(), parameters.toArray()).stream()
                .map(AuditLog::securityEvent).toList();
    }

    private static SecurityEvent securityEvent(Map<String, Object> row) {
        return new SecurityEvent(
                Long.toString(toLong(getColumn(row, "EventId"))),
                toInstant(getColumn(row, "EventTime")).toString(),
                toSeverity(getColumn(row, "Severity")),
                stringValue(getColumn(row, "Category")),
                stringValue(getColumn(row, "Action")),
                nullableInt(getColumn(row, "ActorId")),
                stringValue(getColumn(row, "ActorName")),
                stringValue(getColumn(row, "ProjectCode")),
                stringValue(getColumn(row, "ResourceType")),
                stringValue(getColumn(row, "ResourceId")),
                stringValue(getColumn(row, "Outcome")),
                stringValue(getColumn(row, "CorrelationId"))
        );
    }

    int pruneSecurityEvents(Instant before, int maximum) {
        return database.updateSystem("""
                ;WITH expired AS (
                    SELECT TOP (?) EventId
                    FROM [Audit].[Events]
                    WHERE Category = N'SECURITY' AND EventTime < ?
                    ORDER BY EventTime, EventId
                )
                DELETE FROM expired
                """, maximum, Timestamp.from(before));
    }

    public record SecurityEvent(String id, String occurredAt, Severity severity, String category,
                                String action, Integer actorId, String actorName, String projectCode,
                                String resourceType, String resourceId, String outcome, String correlationId) {
    }

    /**
     * Converts a JDBC result into a public audit record.
     */
    private AuditRecord mapAuditRecord(
            Map<String, Object> row
    ) {

        return new AuditRecord(
                toLong(getColumn(row, "EventId")),
                toInstant(getColumn(row, "EventTime")),
                toSeverity(getColumn(row, "Severity")),
                stringValue(getColumn(row, "Category")),
                stringValue(getColumn(row, "Action")),
                nullableInt(getColumn(row, "ActorId")),
                stringValue(getColumn(row, "ActorName")),
                stringValue(getColumn(row, "ProjectCode")),
                stringValue(getColumn(row, "ResourceType")),
                stringValue(getColumn(row, "ResourceId")),
                stringValue(getColumn(row, "Outcome")),
                stringValue(getColumn(row, "ClientIp")),
                stringValue(getColumn(row, "CorrelationId")),
                stringValue(getColumn(row, "DetailsJson"))
        );
    }

    /*
     * ------------------------------------------------------------
     * Queue statistics
     * ------------------------------------------------------------
     */

    /**
     * Returns current queue and persistence statistics.
     */
    public AuditStatistics getStatistics() {

        return new AuditStatistics(
                eventQueue.size(),
                QUEUE_CAPACITY,
                successfullyWritten.get(),
                failedWrites.get(),
                droppedEvents.get(),
                running.get(),
                acceptingEvents.get()
        );
    }

    /*
     * ------------------------------------------------------------
     * Utility methods
     * ------------------------------------------------------------
     */

    private static String limit(String value, int maximumLength) {

        if (value == null) {
            return null;
        }

        if (value.length() <= maximumLength) {
            return value;
        }

        return value.substring(0, maximumLength);
    }

    private static String requiredString(
            String value,
            String field,
            int maximumLength
    ) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    field + " cannot be empty."
            );
        }

        return limit(value.trim(), maximumLength);
    }

    private static String optionalString(
            String value,
            int maximumLength
    ) {

        if (value == null || value.isBlank()) {
            return null;
        }

        return limit(value.trim(), maximumLength);
    }

    private static Object getColumn(
            Map<String, Object> row,
            String columnName
    ) {

        if (row == null || columnName == null) {
            return null;
        }

        if (row.containsKey(columnName)) {
            return row.get(columnName);
        }

        for (Map.Entry<String, Object> entry : row.entrySet()) {

            if (entry.getKey() != null
                    && entry.getKey().equalsIgnoreCase(columnName)) {

                return entry.getValue();
            }
        }

        return null;
    }

    private static String stringValue(Object value) {

        return value == null
                ? null
                : value.toString();
    }

    private static int toInt(Object value) {

        if (value instanceof Number number) {
            return number.intValue();
        }

        if (value == null) {
            return 0;
        }

        return Integer.parseInt(value.toString());
    }

    private static Integer nullableInt(Object value) {

        if (value == null) {
            return null;
        }

        return toInt(value);
    }

    private static long toLong(Object value) {

        if (value instanceof Number number) {
            return number.longValue();
        }

        if (value == null) {
            return 0L;
        }

        return Long.parseLong(value.toString());
    }

    private static Instant toInstant(Object value) {

        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }

        if (value instanceof java.util.Date date) {
            return date.toInstant();
        }

        if (value instanceof Instant instant) {
            return instant;
        }

        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.toInstant();
        }

        if (value instanceof LocalDateTime dateTime) {
            return dateTime.atZone(ZoneId.systemDefault()).toInstant();
        }

        if (value == null) {
            return Instant.EPOCH;
        }

        // JDBC normalizes SQL Server datetime2 values to local date-time strings.
        // Interpret them in the same zone the driver used to bind the Timestamp.
        TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(
                value.toString(), OffsetDateTime::from, LocalDateTime::from);
        if (parsed instanceof OffsetDateTime dateTime) return dateTime.toInstant();
        return ((LocalDateTime) parsed).atZone(ZoneId.systemDefault()).toInstant();
    }

    private static Severity toSeverity(Object value) {

        if (value == null) {
            return Severity.INFO;
        }

        try {

            return Severity.valueOf(
                    value.toString().toUpperCase()
            );

        } catch (IllegalArgumentException exception) {

            return Severity.INFO;
        }
    }

    /*
     * ------------------------------------------------------------
     * Internal worker record
     * ------------------------------------------------------------
     */

    /**
     * Internal queue item.
     */
    private record QueuedEvent(
            AuditEvent event,
            int attempt
    ) {
    }

    /*
     * ------------------------------------------------------------
     * Public audit models
     * ------------------------------------------------------------
     */

    /**
     * Audit event severity.
     */
    public enum Severity {

        INFO,
        NOTICE,
        WARNING,
        ERROR,
        CRITICAL
    }

    /**
     * Immutable audit event submitted to the queue.
     */
    public record AuditEvent(
            Instant occurredAt,
            Severity severity,
            String category,
            String action,
            Integer actorId,
            String actorName,
            String projectCode,
            String resourceType,
            String resourceId,
            String outcome,
            String clientIp,
            String correlationId,
            Map<String, Object> details
    ) {

        public AuditEvent {

            occurredAt = occurredAt == null
                    ? Instant.now()
                    : occurredAt;

            severity = severity == null
                    ? Severity.INFO
                    : severity;

            category = requiredString(
                    category,
                    "Category",
                    40
            );

            action = requiredString(
                    action,
                    "Action",
                    120
            );

            actorName = optionalString(actorName, 120);
            projectCode = optionalString(projectCode, 31);
            resourceType = optionalString(resourceType, 40);
            resourceId = optionalString(resourceId, 200);

            outcome = requiredString(
                    outcome,
                    "Outcome",
                    20
            );

            clientIp = optionalString(clientIp, 45);
            correlationId = optionalString(correlationId, 64);

            details = details == null
                    ? Map.of()
                    : Collections.unmodifiableMap(
                            new LinkedHashMap<>(details)
                    );
        }
    }

    /**
     * Filter options for audit history queries.
     *
     * Null values mean that the corresponding filter is not applied.
     */
    public record AuditFilter(
            Instant after,
            Instant before,
            Severity severity,
            String category,
            String action,
            Integer actorId,
            String projectCode,
            String outcome,
            int limit
    ) {

        public AuditFilter {

            if (after != null
                    && before != null
                    && after.isAfter(before)) {

                throw new IllegalArgumentException(
                        "The after date cannot be later than the before date."
                );
            }

            category = optionalString(category, 40);
            action = optionalString(action, 120);
            projectCode = optionalString(projectCode, 31);
            outcome = optionalString(outcome, 20);

            limit = Math.max(
                    1,
                    Math.min(MAX_QUERY_LIMIT, limit)
            );
        }

        /**
         * Creates a filter for recent events.
         */
        public static AuditFilter recent(int limit) {

            return new AuditFilter(
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    limit
            );
        }
    }

    /**
     * Persisted audit event returned by search operations.
     */
    public record AuditRecord(
            long eventId,
            Instant occurredAt,
            Severity severity,
            String category,
            String action,
            Integer actorId,
            String actorName,
            String projectCode,
            String resourceType,
            String resourceId,
            String outcome,
            String clientIp,
            String correlationId,
            String detailsJson
    ) {
    }

    /**
     * Current audit queue and persistence statistics.
     */
    public record AuditStatistics(
            int queuedEvents,
            int queueCapacity,
            long successfullyWritten,
            long failedWrites,
            long droppedEvents,
            boolean running,
            boolean acceptingEvents
    ) {
    }
}
