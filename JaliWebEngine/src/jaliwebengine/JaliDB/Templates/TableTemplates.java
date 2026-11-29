package jaliwebengine.JaliDB.Templates;

import static jaliwebengine.JaliDB.Templates.DataTypeTemplates.loadDataTypeFromMetaData;

import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;


public class TableTemplates {

    private static final int METADATA_MAGIC = 0x4A414C54;
    private static final int STATE_MAGIC = 0x4A535441;

    private static final int METADATA_FORMAT_VERSION = 2;
    private static final int STATE_FORMAT_VERSION = 1;

    private static final int MAX_METADATA_SIZE = 16 * 1024 * 1024;
    private static final int MAX_STRING_SIZE = 1024 * 1024;
    private static final int MAX_COLUMNS = 100_000;
    private static final int MAX_CONSTRAINTS = 100_000;

    private static final String METADATA_FILE = "tableMD.bin";
    private static final String STATE_FILE = "tableState.bin";

    private static final String SYSTEM_ROW_ID =
            "system_made_row_id";

    private static final String SYSTEM_DELETED =
            "system_made_is_deleted";

    private static final String SYSTEM_THREAD_LOCK =
            "system_made_row_threadLock_id";


    private final String tableName;

    private final ArrayList<ColumnTemplates> columns;

    private final DirectoryManager tableBaseDir;

    private final ArrayList<ConstraintsTemplates> constraints;

    private final FileManager metadataFile;

    private final FileManager stateFile;

    private final int rowByteSize;

    private boolean hasDeletedRows;


    // =========================================================
    // TABLE CREATION
    // =========================================================

    public TableTemplates(
            String tableName,
            ArrayList<ColumnTemplates> columns,
            DirectoryManager databaseDir,
            ArrayList<ConstraintsTemplates> constraints
    ) throws Exception {

        validateInputs(
                tableName,
                columns,
                databaseDir,
                constraints
        );

        this.tableName = tableName;

        this.columns = new ArrayList<>();

        this.constraints = new ArrayList<>();

        // System columns are automatically created.

        this.columns.add(new ColumnTemplates(
                SYSTEM_ROW_ID,
                loadDataTypeFromMetaData("numeric(10)")
        ));

        this.columns.add(new ColumnTemplates(
                SYSTEM_DELETED,
                loadDataTypeFromMetaData("boolean")
        ));

        this.columns.add(new ColumnTemplates(
                SYSTEM_THREAD_LOCK,
                loadDataTypeFromMetaData("numeric(10)")
        ));

        Set<String> columnNames = new HashSet<>();

        for (ColumnTemplates column : this.columns) {
            columnNames.add(normalizeName(column.columnName));
        }

        for (ColumnTemplates column : columns) {

            if (column == null) {
                throw new IllegalArgumentException(
                        "A table cannot contain a null column."
                );
            }

            String normalizedName =
                    normalizeName(column.columnName);

            if (normalizedName.isBlank()) {
                throw new IllegalArgumentException(
                        "Column names cannot be empty."
                );
            }

            if (!columnNames.add(normalizedName)) {
                throw new IllegalArgumentException(
                        "Duplicate or reserved column name: "
                                + column.columnName
                );
            }

            this.columns.add(column);
        }

        if (columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "A table must have at least one user-defined column."
            );
        }

        this.constraints.addAll(constraints);

        validateConstraints();

        this.rowByteSize = calculateRowByteSize();

        this.tableBaseDir =
                databaseDir.createInnerDir(tableName);

        this.metadataFile =
                tableBaseDir.createInnerFile(METADATA_FILE);

        this.stateFile =
                tableBaseDir.createInnerFile(STATE_FILE);

        this.hasDeletedRows = false;

        saveMetadata();

        saveState();
    }


    // =========================================================
    // PRIVATE CONSTRUCTOR FOR LOADED TABLES
    // =========================================================

    private TableTemplates(
            String tableName,
            ArrayList<ColumnTemplates> columns,
            DirectoryManager tableBaseDir,
            ArrayList<ConstraintsTemplates> constraints,
            boolean hasDeletedRows
    ) throws Exception {

        if (tableName == null || tableName.isBlank()
                || columns == null || columns.isEmpty()
                || tableBaseDir == null || constraints == null) {

            throw new IllegalArgumentException(
                    "Invalid persisted table metadata."
            );
        }

        this.tableName = tableName;

        this.columns = new ArrayList<>(columns);

        this.tableBaseDir = tableBaseDir;

        this.constraints = new ArrayList<>(constraints);

        validateLoadedColumns();

        validateConstraints();

        this.rowByteSize = calculateRowByteSize();

        this.hasDeletedRows = hasDeletedRows;

        this.metadataFile =
                tableBaseDir.getFile(METADATA_FILE);

        this.stateFile =
                tableBaseDir.getFile(STATE_FILE);

        if (metadataFile == null || stateFile == null) {
            throw new IOException(
                    "Table metadata or state file is missing."
            );
        }
    }


    // =========================================================
    // INPUT VALIDATION
    // =========================================================

    private void validateInputs(
            String tableName,
            ArrayList<ColumnTemplates> columns,
            DirectoryManager databaseDir,
            ArrayList<ConstraintsTemplates> constraints
    ) {

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be empty."
            );
        }

        if (columns == null) {
            throw new IllegalArgumentException(
                    "Column list cannot be null."
            );
        }

        if (databaseDir == null) {
            throw new IllegalArgumentException(
                    "Database directory cannot be null."
            );
        }

        if (constraints == null) {
            throw new IllegalArgumentException(
                    "Constraint list cannot be null."
            );
        }
    }


    private void validateLoadedColumns() {

        Set<String> names = new HashSet<>();

        for (ColumnTemplates column : columns) {

            if (column == null
                    || column.columnName == null
                    || column.columnName.isBlank()) {

                throw new IllegalArgumentException(
                        "Persisted table contains an invalid column."
                );
            }

            if (!names.add(normalizeName(column.columnName))) {
                throw new IllegalArgumentException(
                        "Persisted table contains duplicate columns."
                );
            }
        }

        if (columns.size() < 4
                || !columns.get(0).columnName.equals(SYSTEM_ROW_ID)
                || !columns.get(1).columnName.equals(SYSTEM_DELETED)
                || !columns.get(2).columnName.equals(SYSTEM_THREAD_LOCK)) {

            throw new IllegalArgumentException(
                    "Persisted table is missing required system columns."
            );
        }
    }


    private void validateConstraints() throws Exception {

        Set<String> existingColumns = new HashSet<>();

        for (ColumnTemplates column : columns) {
            existingColumns.add(normalizeName(column.columnName));
        }

        for (ConstraintsTemplates constraint : constraints) {

            if (constraint == null) {
                throw new IllegalArgumentException(
                        "A table cannot contain a null constraint."
                );
            }

            for (ColumnTemplates constrainedColumn
                    : constraint.columnNames.values()) {

                if (constrainedColumn == null
                        || !existingColumns.contains(
                                normalizeName(constrainedColumn.columnName)
                        )) {

                    throw new Exception(
                            "Constraint references a column "
                                    + "that does not belong to this table."
                    );
                }
            }
        }
    }


    // =========================================================
    // TABLE LOADING
    // =========================================================

    public static TableTemplates loadFromDisk(
            String tableName,
            DirectoryManager databaseDir
    ) throws Exception {

        if (tableName == null || tableName.isBlank()
                || databaseDir == null) {

            throw new IllegalArgumentException(
                    "Table name and database directory are required."
            );
        }

        DirectoryManager tableDir =
                databaseDir.getDir(tableName);

        if (tableDir == null) {
            throw new IOException(
                    "Table directory does not exist: " + tableName
            );
        }

        FileManager metadataFile =
                tableDir.getFile(METADATA_FILE);

        FileManager stateFile =
                tableDir.getFile(STATE_FILE);

        if (metadataFile == null || stateFile == null) {
            throw new IOException(
                    "Table metadata or state file is missing: "
                            + tableName
            );
        }

        byte[] metadataBytes = metadataFile.readAllBytes();

        if (metadataBytes.length == 0
                || metadataBytes.length > MAX_METADATA_SIZE) {

            throw new IOException(
                    "Invalid table metadata file size."
            );
        }

        String storedTableName;

        int storedRowByteSize;

        ArrayList<ColumnTemplates> columns =
                new ArrayList<>();

        ArrayList<ConstraintsTemplates> constraints =
                new ArrayList<>();

        try (DataInputStream input = new DataInputStream(
                new ByteArrayInputStream(metadataBytes))) {

            int magic = input.readInt();

            int version = input.readInt();

            if (magic != METADATA_MAGIC) {
                throw new IOException(
                        "Invalid table metadata signature."
                );
            }

            if (version != METADATA_FORMAT_VERSION) {
                throw new IOException(
                        "Unsupported table metadata version: "
                                + version
                                + ". Migration is required."
                );
            }

            storedTableName = readString(input);

            storedRowByteSize = input.readInt();

            if (storedRowByteSize < 0) {
                throw new IOException(
                        "Invalid persisted row byte size."
                );
            }

            int columnCount = input.readInt();

            if (columnCount < 1
                    || columnCount > MAX_COLUMNS) {

                throw new IOException(
                        "Invalid column count in table metadata."
                );
            }

            for (int i = 0; i < columnCount; i++) {

                String columnName = readString(input);

                String dataTypeMetadata = readString(input);

                DataTypeTemplates dataType =
                        DataTypeTemplates.loadDataTypeFromMetaData(
                                dataTypeMetadata
                        );

                columns.add(
                        new ColumnTemplates(columnName, dataType)
                );
            }

            int constraintCount = input.readInt();

            if (constraintCount < 0
                    || constraintCount > MAX_CONSTRAINTS) {

                throw new IOException(
                        "Invalid constraint count in table metadata."
                );
            }

            for (int i = 0; i < constraintCount; i++) {

                String constraintName = readString(input);

                int constrainedColumnCount = input.readInt();

                if (constrainedColumnCount < 1
                        || constrainedColumnCount > columnCount) {

                    throw new IOException(
                            "Invalid constrained column count."
                    );
                }

                HashMap<String, ColumnTemplates> constrainedColumns =
                        new LinkedHashMap<>();

                for (int j = 0; j < constrainedColumnCount; j++) {

                    String columnName = readString(input);

                    ColumnTemplates column =
                            findColumn(columns, columnName);

                    if (column == null) {
                        throw new IOException(
                                "Constraint references missing column: "
                                        + columnName
                        );
                    }

                    String normalizedName =
                            normalizeNameStatic(columnName);

                    if (constrainedColumns.put(
                            normalizedName,
                            column
                    ) != null) {

                        throw new IOException(
                                "Duplicate column in persisted constraint."
                        );
                    }
                }

                int startingIndex = input.readInt();

                int countIndexBy = input.readInt();

                String checkExpression =
                        readNullableString(input);

                String relatedTable =
                        readNullableString(input);

                constraints.add(
                        reconstructConstraint(
                                constraintName,
                                constrainedColumns,
                                startingIndex,
                                countIndexBy,
                                checkExpression,
                                relatedTable
                        )
                );
            }

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing bytes in table metadata."
                );
            }
        }

        if (!storedTableName.equals(tableName)) {
            throw new IOException(
                    "Table name in metadata does not match its directory."
            );
        }

        boolean deletedRows =
                loadDeletedRowsState(stateFile);

        TableTemplates table = new TableTemplates(
                storedTableName,
                columns,
                tableDir,
                constraints,
                deletedRows
        );

        if (table.getRowByteSize() != storedRowByteSize) {
            throw new IOException(
                    "Persisted row size does not match "
                            + "the reconstructed schema."
            );
        }

        return table;
    }


    // =========================================================
    // CONSTRAINT RECONSTRUCTION
    // =========================================================

    private static ConstraintsTemplates reconstructConstraint(
            String constraintName,
            HashMap<String, ColumnTemplates> columns,
            int startingIndex,
            int countIndexBy,
            String checkExpression,
            String relatedTable
    ) {

        String normalized =
                constraintName.toLowerCase(Locale.ROOT);

        switch (normalized) {

            case "not null":

            case "primary key":

                requireSingleColumn(columns);

                return new ConstraintsTemplates(
                        normalized,
                        columns.values().iterator().next()
                );

            case "identity":

                requireSingleColumn(columns);

                return new ConstraintsTemplates(
                        "identity",
                        columns.values().iterator().next(),
                        startingIndex,
                        countIndexBy
                );

            case "unique":

                return new ConstraintsTemplates(
                        "unique",
                        columns
                );

            case "check":

                if (checkExpression == null
                        || checkExpression.isBlank()) {

                    throw new IllegalArgumentException(
                            "Persisted CHECK expression is missing."
                    );
                }

                return new ConstraintsTemplates(
                        "check",
                        columns,
                        checkExpression
                );

            case "related":

                requireSingleColumn(columns);

                if (relatedTable == null
                        || relatedTable.isBlank()) {

                    throw new IllegalArgumentException(
                            "Persisted RELATED table name is missing."
                    );
                }

                return new ConstraintsTemplates(
                        "related",
                        columns.values().iterator().next(),
                        relatedTable
                );

            default:

                throw new IllegalArgumentException(
                        "Unknown persisted constraint: "
                                + constraintName
                );
        }
    }


    private static void requireSingleColumn(
            HashMap<String, ColumnTemplates> columns
    ) {

        if (columns.size() != 1) {
            throw new IllegalArgumentException(
                    "This constraint requires exactly one column."
            );
        }
    }


    private static ColumnTemplates findColumn(
            List<ColumnTemplates> columns,
            String name
    ) {

        for (ColumnTemplates column : columns) {

            if (column.columnName.equalsIgnoreCase(name)) {
                return column;
            }
        }

        return null;
    }


    // =========================================================
    // ROW SIZE
    // =========================================================

    private int calculateRowByteSize() {

        int total = 0;

        for (ColumnTemplates column : columns) {

            total = Math.addExact(
                    total,
                    column.getColumnByteSize()
            );
        }

        return total;
    }


    // =========================================================
    // NAME NORMALIZATION
    // =========================================================

    private String normalizeName(String name) {

        if (name == null) {
            return "";
        }

        return name.trim().toLowerCase(Locale.ROOT);
    }


    private static String normalizeNameStatic(String name) {

        if (name == null) {
            return "";
        }

        return name.trim().toLowerCase(Locale.ROOT);
    }


    // =========================================================
    // METADATA PERSISTENCE
    // =========================================================

    private void saveMetadata() throws IOException {

        ByteArrayOutputStream buffer =
                new ByteArrayOutputStream();

        try (DataOutputStream output =
                     new DataOutputStream(buffer)) {

            output.writeInt(METADATA_MAGIC);

            output.writeInt(METADATA_FORMAT_VERSION);

            writeString(output, tableName);

            output.writeInt(rowByteSize);

            output.writeInt(columns.size());

            for (ColumnTemplates column : columns) {

                writeString(output, column.columnName);

                writeString(
                        output,
                        column.getDataType().genMetaData()
                );
            }

            output.writeInt(constraints.size());

            for (ConstraintsTemplates constraint : constraints) {

                writeString(
                        output,
                        constraint.constraint.getName()
                );

                List<ColumnTemplates> constrainedColumns =
                        constraint.getColumns();

                output.writeInt(constrainedColumns.size());

                for (ColumnTemplates column : constrainedColumns) {
                    writeString(output, column.columnName);
                }

                output.writeInt(
                        constraint.getStartingIndex()
                );

                output.writeInt(
                        constraint.getCountIndexBy()
                );

                writeNullableString(
                        output,
                        constraint.getCheckExpression()
                );

                writeNullableString(
                        output,
                        constraint.getRelatedToTable()
                );
            }
        }

        byte[] bytes = buffer.toByteArray();

        if (bytes.length > MAX_METADATA_SIZE) {
            throw new IOException(
                    "Table metadata exceeds the maximum supported size."
            );
        }

        metadataFile.overwriteAll(bytes);

        metadataFile.force(true);
    }


    // =========================================================
    // STATE PERSISTENCE
    // =========================================================

    private void saveState() throws IOException {

        ByteArrayOutputStream buffer =
                new ByteArrayOutputStream();

        try (DataOutputStream output =
                     new DataOutputStream(buffer)) {

            output.writeInt(STATE_MAGIC);

            output.writeInt(STATE_FORMAT_VERSION);

            output.writeBoolean(hasDeletedRows);
        }

        stateFile.overwriteAll(buffer.toByteArray());

        stateFile.force(true);
    }


    private static boolean loadDeletedRowsState(
            FileManager stateFile
    ) throws IOException {

        byte[] bytes = stateFile.readAllBytes();

        if (bytes.length != 9) {
            throw new IOException(
                    "Invalid table state file size."
            );
        }

        try (DataInputStream input = new DataInputStream(
                new ByteArrayInputStream(bytes))) {

            if (input.readInt() != STATE_MAGIC) {
                throw new IOException(
                        "Invalid table state signature."
                );
            }

            if (input.readInt() != STATE_FORMAT_VERSION) {
                throw new IOException(
                        "Unsupported table state version."
                );
            }

            boolean deletedRows = input.readBoolean();

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing bytes in table state."
                );
            }

            return deletedRows;
        }
    }


    // =========================================================
    // STRING SERIALIZATION
    // =========================================================

    private static void writeString(
            DataOutputStream output,
            String value
    ) throws IOException {

        byte[] bytes =
                value.getBytes(StandardCharsets.UTF_8);

        output.writeInt(bytes.length);

        output.write(bytes);
    }


    private static String readString(
            DataInputStream input
    ) throws IOException {

        int length = input.readInt();

        if (length < 0
                || length > MAX_STRING_SIZE
                || length > input.available()) {

            throw new IOException(
                    "Invalid string length in table metadata."
            );
        }

        byte[] bytes = new byte[length];

        input.readFully(bytes);

        return new String(bytes, StandardCharsets.UTF_8);
    }


    private static void writeNullableString(
            DataOutputStream output,
            String value
    ) throws IOException {

        output.writeBoolean(value != null);

        if (value != null) {
            writeString(output, value);
        }
    }


    private static String readNullableString(
            DataInputStream input
    ) throws IOException {

        if (!input.readBoolean()) {
            return null;
        }

        return readString(input);
    }


    // =========================================================
    // DELETE STATE MANAGEMENT
    // =========================================================

    public synchronized void markHasDeletedRows()
            throws IOException {

        if (!hasDeletedRows) {

            hasDeletedRows = true;

            saveState();
        }
    }


    public synchronized void clearDeletedRowsFlag()
            throws IOException {

        if (hasDeletedRows) {

            hasDeletedRows = false;

            saveState();
        }
    }


    public synchronized boolean hasDeletedRows() {
        return hasDeletedRows;
    }


    // =========================================================
    // GETTERS
    // =========================================================

    public String getTableName() {
        return tableName;
    }


    public int getRowByteSize() {
        return rowByteSize;
    }


    public DirectoryManager getTableBaseDir() {
        return tableBaseDir;
    }


    public List<ColumnTemplates> getColumns() {

        return Collections.unmodifiableList(
                new ArrayList<>(columns)
        );
    }


    public List<ConstraintsTemplates> getConstraints() {

        return Collections.unmodifiableList(
                new ArrayList<>(constraints)
        );
    }
}