package jaliwebengine.JaliDB.Storage;

import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliDB.Templates.TableTemplates;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

public final class TableRuntimeRegistry implements AutoCloseable {

    @FunctionalInterface
    public interface TableOperation<T> {
        T execute(TableManager manager) throws Exception;
    }

    private static final class TableKey {

        private final String databaseName;
        private final String tableName;

        private TableKey(String databaseName, String tableName) {
            this.databaseName = databaseName.toLowerCase();
            this.tableName = tableName.toLowerCase();
        }

        @Override
        public boolean equals(Object object) {

            if (this == object) {
                return true;
            }

            if (!(object instanceof TableKey)) {
                return false;
            }

            TableKey other = (TableKey) object;

            return databaseName.equals(other.databaseName)
                    && tableName.equals(other.tableName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(databaseName, tableName);
        }
    }

    private static final class RuntimeEntry {

        private final TableManager manager;

        private RuntimeEntry(TableManager manager) {
            this.manager = manager;
        }
    }

    private final Map<TableKey, RuntimeEntry> runtimes;
    private final Map<TableKey, Object> tableLocks;

    private boolean closed;

    public TableRuntimeRegistry() {

        this.runtimes = new HashMap<>();
        this.tableLocks = new HashMap<>();
        this.closed = false;
    }

    /**
     * Executes an operation against a shared table runtime.
     *
     * Operations targeting the same table are serialized.
     * Operations targeting different tables can execute concurrently.
     */
    public <T> T execute(
            DataBaseTemplates database,
            String tableName,
            TableOperation<T> operation
    ) throws Exception {

        Objects.requireNonNull(
                database,
                "Database cannot be null."
        );

        Objects.requireNonNull(
                operation,
                "Table operation cannot be null."
        );

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be blank."
            );
        }

        String databaseName = database.getDBName();

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be blank."
            );
        }

        TableKey key = new TableKey(databaseName, tableName);

        Object lock = getTableLock(key);

        synchronized (lock) {

            RuntimeEntry entry;

            synchronized (this) {

                ensureOpen();

                entry = runtimes.get(key);

                if (entry == null) {

                    TableTemplates table =
                            database.getTable(tableName);

                    TableManager manager =
                            TableRuntimeFactory.open(table);

                    entry = new RuntimeEntry(manager);

                    runtimes.put(key, entry);
                }
            }

            return operation.execute(entry.manager);
        }
    }

    /**
     * Closes and removes a table runtime without dropping
     * the table's persistent metadata or data.
     */
    public void closeTable(
            String databaseName,
            String tableName
    ) {

        TableKey key = createKey(databaseName, tableName);

        Object lock = getTableLock(key);

        synchronized (lock) {

            RuntimeEntry entry;

            synchronized (this) {

                entry = runtimes.remove(key);
            }

            if (entry != null) {
                entry.manager.close();
            }
        }
    }

    /**
     * Closes a table runtime and drops the table metadata.
     *
     * The operation is coordinated with other operations
     * targeting the same table.
     */
    public void dropTable(
            DataBaseTemplates database,
            String tableName
    ) throws Exception {

        Objects.requireNonNull(
                database,
                "Database cannot be null."
        );

        TableKey key = createKey(
                database.getDBName(),
                tableName
        );

        Object lock = getTableLock(key);

        synchronized (lock) {

            RuntimeEntry entry;

            synchronized (this) {

                ensureOpen();

                entry = runtimes.remove(key);
            }

            if (entry != null) {
                entry.manager.close();
            }

            database.dropTable(tableName);
        }
    }

    /**
     * Closes all runtimes belonging to a database.
     */
    public void closeDatabase(String databaseName) {

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be blank."
            );
        }

        String normalized =
                databaseName.toLowerCase();

        List<TableKey> keys = new ArrayList<>();

        synchronized (this) {

            for (TableKey key : runtimes.keySet()) {

                if (key.databaseName.equals(normalized)) {
                    keys.add(key);
                }
            }
        }

        for (TableKey key : keys) {

            Object lock = getTableLock(key);

            synchronized (lock) {

                RuntimeEntry entry;

                synchronized (this) {

                    entry = runtimes.remove(key);
                }

                if (entry != null) {
                    entry.manager.close();
                }
            }
        }
    }

    /**
     * Returns the number of currently open table runtimes.
     */
    public synchronized int getOpenRuntimeCount() {
        return runtimes.size();
    }

    public synchronized boolean isClosed() {
        return closed;
    }

    /**
     * Closes every managed table runtime.
     */
    public void closeAll() {

        List<TableKey> keys;

        synchronized (this) {

            if (closed) {
                return;
            }

            closed = true;

            keys = new ArrayList<>(runtimes.keySet());
        }

        for (TableKey key : keys) {

            Object lock = getTableLock(key);

            synchronized (lock) {

                RuntimeEntry entry;

                synchronized (this) {

                    entry = runtimes.remove(key);
                }

                if (entry != null) {
                    entry.manager.close();
                }
            }
        }

        synchronized (this) {
            tableLocks.clear();
        }
    }

    @Override
    public void close() {
        closeAll();
    }

    private synchronized Object getTableLock(TableKey key) {

        return tableLocks.computeIfAbsent(
                key,
                ignored -> new Object()
        );
    }

    private TableKey createKey(
            String databaseName,
            String tableName
    ) {

        if (databaseName == null || databaseName.isBlank()) {
            throw new IllegalArgumentException(
                    "Database name cannot be blank."
            );
        }

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be blank."
            );
        }

        return new TableKey(databaseName, tableName);
    }

    private synchronized void ensureOpen() {

        if (closed) {
            throw new IllegalStateException(
                    "Table runtime registry is closed."
            );
        }
    }
}