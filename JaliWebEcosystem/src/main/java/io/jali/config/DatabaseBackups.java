package io.jali.config;

import io.jali.core.Core;
import io.jali.database.Database;
import io.jali.logging.AuditLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Full copy-only SQL Server backups of the configured local system database. */
public final class DatabaseBackups implements Core.Subsystem {

    private static final Logger LOGGER = Logger.getLogger(DatabaseBackups.class.getName());
    private static final String MANAGED_DIRECTORY = "jali-sql-backups";
    private static final String FILE_RECORD = "file.";
    private static final Pattern FILE_NAME =
            Pattern.compile("jali-system-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.bak");
    private static final Settings DEFAULTS = new Settings(false, "", 24, 30);

    private final Database database;
    private final AuditLog audit;
    private Map<String, String> state = new LinkedHashMap<>();
    private ScheduledExecutorService executor;
    private Path stateFile;
    private Path suggestedFolder;
    private boolean running;
    private boolean unreadable;

    public DatabaseBackups(Database database, AuditLog audit) {
        this.database = Objects.requireNonNull(database);
        this.audit = Objects.requireNonNull(audit);
    }

    @Override
    public synchronized void start(Core core) {
        if (executor != null) return;
        stateFile = core.configuration().getConfigDirectory().resolve("database-backups.properties");
        suggestedFolder = core.homeDirectory().resolve("backups");
        state = new LinkedHashMap<>();
        unreadable = false;
        try {
            if (!Files.notExists(stateFile, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(stateFile, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Backup state is not a regular file.");
                }
                Properties properties = new Properties();
                try (var reader = Files.newBufferedReader(stateFile, StandardCharsets.UTF_8)) {
                    properties.load(reader);
                }
                for (String key : properties.stringPropertyNames()) {
                    state.put(key, properties.getProperty(key));
                }
                Settings saved = settings();
                validateValues(saved);
                if (saved.enabled()) {
                    Instant.parse(state.get("nextRunAt"));
                }
            }
        } catch (IOException | RuntimeException exception) {
            unreadable = true;
            state.clear();
            state.put("lastError", "Jali could not read the backup settings. Scheduled backups are disabled.");
            LOGGER.warning("Could not read the database backup state.");
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "jali-database-backup");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::checkSchedule, 0, 30, TimeUnit.SECONDS);
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        running = false;
    }

    public synchronized Map<String, Object> status() {
        Settings settings = settings();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", settings.enabled());
        result.put("folder", settings.folder());
        result.put("intervalHours", settings.intervalHours());
        result.put("retentionDays", settings.retentionDays());
        result.put("running", running);
        result.put("lastRunAt", state.get("lastRunAt"));
        result.put("lastSuccessAt", state.get("lastSuccessAt"));
        result.put("nextRunAt", settings.enabled() ? state.get("nextRunAt") : null);
        result.put("lastError", state.get("lastError"));
        result.put("suggestedFolder", suggestedFolder.toString());
        result.put("managedSubdirectory", MANAGED_DIRECTORY);
        return result;
    }

    public synchronized Map<String, Object> save(Settings requested) throws IOException {
        requireIdle();
        validateValues(requested);
        String folder = requested.folder().isBlank() ? "" : validateFolder(requested.folder()).toString();
        Settings updated = new Settings(requested.enabled(), folder, requested.intervalHours(), requested.retentionDays());
        Settings previous = settings();
        if (updated.equals(previous)) return status();

        Map<String, String> next = new LinkedHashMap<>(state);
        next.put("enabled", String.valueOf(updated.enabled()));
        next.put("folder", updated.folder());
        next.put("intervalHours", String.valueOf(updated.intervalHours()));
        next.put("retentionDays", String.valueOf(updated.retentionDays()));
        if (updated.enabled()) {
            next.put("nextRunAt", Instant.now().plus(updated.intervalHours(), ChronoUnit.HOURS).toString());
        } else {
            next.remove("nextRunAt");
        }
        persist(next);
        return status();
    }

    synchronized Map<String, Object> runNow(BackupActor actor) throws IOException {
        requireIdle();
        Settings settings = settings();
        if (settings.folder().isBlank()) {
            throw new IllegalStateException("Save a backup folder before running a backup.");
        }
        if (!database.isSystemDatabaseConfigured()) {
            throw new IllegalStateException("Configure the local system database before running a backup.");
        }
        validateFolder(settings.folder());
        Instant now = Instant.now();
        markStarted(settings, now);
        ScheduledExecutorService worker = executor;
        recordAudit(actor, "DATABASE_BACKUP_REQUESTED", "SUCCESS");
        worker.execute(() -> runBackup(worker, settings, actor));
        return status();
    }

    private void checkSchedule() {
        ScheduledExecutorService worker;
        Settings settings;
        synchronized (this) {
            if (executor == null || running || unreadable) return;
            settings = settings();
            Instant now = Instant.now();
            if (!settings.enabled() || now.isBefore(Instant.parse(state.get("nextRunAt")))) return;
            try {
                markStarted(settings, now);
            } catch (IOException exception) {
                state.put("lastError", "Jali could not save the backup state. No backup was started.");
                state.put("nextRunAt", now.plus(settings.intervalHours(), ChronoUnit.HOURS).toString());
                LOGGER.warning("Could not persist the start of the scheduled database backup.");
                return;
            }
            worker = executor;
        }
        runBackup(worker, settings, new BackupActor(null, "SYSTEM", null, AuditLog.correlationId(null)));
    }

    private void markStarted(Settings settings, Instant now) throws IOException {
        Map<String, String> next = new LinkedHashMap<>(state);
        next.put("lastRunAt", now.toString());
        next.remove("lastError");
        if (settings.enabled()) {
            next.put("nextRunAt", now.plus(settings.intervalHours(), ChronoUnit.HOURS).toString());
        }
        persist(next);
        running = true;
    }

    private void runBackup(ScheduledExecutorService worker, Settings settings, BackupActor actor) {
        String error = null;
        try {
            Path directory = managedDirectory(settings.folder());
            String name = "jali-system-" + UUID.randomUUID() + ".bak";
            Path file = directory.resolve(name);
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The new backup path is not available.");
            }
            database.backupLocalSystemDatabase(file);
            if (!directory.equals(validateFolder(directory.toString()))) {
                throw new IOException("The managed backup directory changed during the backup.");
            }
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile() || attributes.size() == 0) {
                throw new IOException("SQL Server did not produce a readable backup file.");
            }
            recordBackup(worker, settings, directory, name, attributes);
        } catch (Database.DatabaseException exception) {
            error = exception.getMessage();
        } catch (IOException | RuntimeException exception) {
            error = "Jali could not create or record the backup. Check that the backup folder is available to Jali and SQL Server.";
        } finally {
            synchronized (this) {
                if (executor == worker) {
                    running = false;
                    if (error != null) {
                        LOGGER.warning(error);
                        Map<String, String> next = new LinkedHashMap<>(state);
                        next.put("lastError", error);
                        try {
                            persist(next);
                        } catch (IOException exception) {
                            state.put("lastError", error);
                        }
                    }
                    recordAudit(actor, "DATABASE_BACKUP_COMPLETED", error == null ? "SUCCESS" : "FAILED");
                }
            }
        }
    }

    private void recordAudit(BackupActor actor, String action, String outcome) {
        audit.record("SUCCESS".equals(outcome) ? AuditLog.Severity.INFO : AuditLog.Severity.WARNING,
                "SECURITY", action, actor.id(), actor.name(), null, "DATABASE_BACKUP", "SYSTEM_DATABASE",
                outcome, actor.sourceIp(), actor.correlationId(), Map.of());
    }

    private synchronized void recordBackup(ScheduledExecutorService worker, Settings settings, Path directory,
                                           String name, BasicFileAttributes attributes) throws IOException {
        if (executor != worker) return;
        Instant completedAt = Instant.now();
        String key = FILE_RECORD + name;
        Map<String, String> next = new LinkedHashMap<>(state);
        next.put("lastSuccessAt", completedAt.toString());
        next.put(key, directory.toString());
        next.put(key + ".created", completedAt.toString());
        next.put(key + ".size", String.valueOf(attributes.size()));
        next.put(key + ".fileCreated", attributes.creationTime().toString());
        next.put(key + ".modified", attributes.lastModifiedTime().toString());
        if (attributes.fileKey() != null) {
            next.put(key + ".fileKey", attributes.fileKey().toString());
        }
        persist(next);
        try {
            pruneRecordedBackups(directory, completedAt.minus(settings.retentionDays(), ChronoUnit.DAYS), name);
        } catch (IOException exception) {
            state.put("lastError", "The backup completed, but Jali could not save the retention results.");
            LOGGER.warning("Could not save database backup retention results.");
        }
    }

    private void pruneRecordedBackups(Path directory, Instant cutoff, String newFile) throws IOException {
        Map<String, String> next = new LinkedHashMap<>(state);
        boolean failed = false;
        for (String key : new ArrayList<>(state.keySet())) {
            if (!key.startsWith(FILE_RECORD)) continue;
            String name = key.substring(FILE_RECORD.length());
            if (!FILE_NAME.matcher(name).matches() || name.equals(newFile)
                    || !directory.toString().equals(state.get(key))) continue;
            try {
                String created = state.get(key + ".created");
                if (created == null || !Instant.parse(created).isBefore(cutoff)) continue;
                Path file = directory.resolve(name);
                if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                    BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class,
                            LinkOption.NOFOLLOW_LINKS);
                    if (!attributes.isRegularFile()
                            || !String.valueOf(attributes.size()).equals(state.get(key + ".size"))
                            || !attributes.creationTime().toString().equals(state.get(key + ".fileCreated"))
                            || !attributes.lastModifiedTime().toString().equals(state.get(key + ".modified"))
                            || !Objects.equals(Objects.toString(attributes.fileKey(), null), state.get(key + ".fileKey"))) {
                        continue;
                    }
                    if (!directory.equals(validateFolder(directory.toString()))) {
                        throw new IOException("The managed backup directory changed before retention.");
                    }
                    Files.delete(file);
                }
                next.remove(key);
                next.remove(key + ".created");
                next.remove(key + ".size");
                next.remove(key + ".fileCreated");
                next.remove(key + ".modified");
                next.remove(key + ".fileKey");
            } catch (IOException | RuntimeException exception) {
                failed = true;
            }
        }
        if (failed) next.put("lastError", "The backup completed, but Jali could not remove some expired backup files.");
        if (!next.equals(state)) persist(next);
    }

    private void persist(Map<String, String> next) throws IOException {
        Configuration.saveProperties(stateFile, next, "Jali SQL Server backup settings and managed files");
        state = next;
    }

    private Settings settings() {
        return new Settings(
                Boolean.parseBoolean(state.getOrDefault("enabled", "false")),
                state.getOrDefault("folder", DEFAULTS.folder()),
                Integer.parseInt(state.getOrDefault("intervalHours", String.valueOf(DEFAULTS.intervalHours()))),
                Integer.parseInt(state.getOrDefault("retentionDays", String.valueOf(DEFAULTS.retentionDays()))));
    }

    private void requireIdle() {
        if (executor == null || unreadable) throw new IllegalStateException("Backup settings are unavailable.");
        if (running) throw new IllegalStateException("A database backup is already running.");
    }

    private static void validateValues(Settings settings) {
        if (settings.intervalHours() < 1 || settings.intervalHours() > 8760
                || settings.retentionDays() < 1 || settings.retentionDays() > 3650) {
            throw new IllegalArgumentException("Use an interval of 1–8,760 hours and retention of 1–3,650 days.");
        }
        if (settings.enabled() && settings.folder().isBlank()) {
            throw new IllegalArgumentException("Set a backup folder before enabling the schedule.");
        }
    }

    private static Path validateFolder(String value) {
        if (value.length() > 1024 || value.startsWith("\\\\") || value.startsWith("//")) {
            throw new IllegalArgumentException("Use a local absolute backup folder path.");
        }
        Path folder = Path.of(value).normalize();
        if (!folder.isAbsolute() || folder.getParent() == null) {
            throw new IllegalArgumentException("Use a local absolute backup folder path below the drive root.");
        }
        try {
            for (Path path = folder; path != null; path = path.getParent()) {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class,
                        LinkOption.NOFOLLOW_LINKS);
                if (!attributes.isDirectory() || attributes.isSymbolicLink() || attributes.isOther()
                        || Files.exists(path.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalArgumentException("Use a backup folder outside Git checkouts and directory links.");
                }
            }
            Path real = folder.toRealPath();
            if (!Files.isWritable(real) || !real.equals(folder.toRealPath(LinkOption.NOFOLLOW_LINKS))) {
                throw new IllegalArgumentException("Jali needs write access to the local backup folder.");
            }
            return real;
        } catch (IOException exception) {
            throw new IllegalArgumentException("Choose an existing backup folder accessible to Jali.", exception);
        }
    }

    private static Path managedDirectory(String folder) throws IOException {
        Path directory = validateFolder(folder).resolve(MANAGED_DIRECTORY);
        try {
            Files.createDirectory(directory);
        } catch (FileAlreadyExistsException ignored) {
            // Validate the existing directory with the same checks as a newly created one.
        }
        return validateFolder(directory.toString());
    }

    public record Settings(boolean enabled, String folder, int intervalHours, int retentionDays) {
        public Settings {
            Objects.requireNonNull(folder);
        }
    }

    record BackupActor(Integer id, String name, String sourceIp, String correlationId) { }
}
