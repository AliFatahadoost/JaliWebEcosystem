package JaliDB.InstructionCompilerEngine;

import JaliDB.Utils.DBConstraintTypesEnum;
import JaliDB.Utils.DBDataTypeEnum;
import JaliDB.Utils.HashingString;
import jaliwebengine.JaliWebEngine;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class InsertToTableQueueExecutionEngine {

    private static final Charset CHARSET = StandardCharsets.UTF_8;

    public static void readInstructionInsertToTable() {
        if (JaliWebEngine.selectedDB == null || JaliWebEngine.selectedDB.isBlank()) {
            System.out.println("no database has been selected");
            return;
        }

        Path queueFile = Paths.get(JaliWebEngine.selectedDB)
                .resolve("QueueFolder")
                .resolve("InsertQueue.txt");

        if (!Files.exists(queueFile)) {
            System.out.println("the insert Queue couldn't be found");
            return;
        }

        List<String> queueLines;
        try {
            queueLines = Files.readAllLines(queueFile, CHARSET);
        } catch (IOException e) {
            System.out.println("something went wrong trying to load the insert queue : " + e.getMessage());
            return;
        }

        List<InsertBlock> blocks = parseBlocks(queueLines);
        if (blocks.isEmpty()) return;

        LinkedHashMap<String, List<InsertBlock>> blocksByTable = new LinkedHashMap<>();
        Map<InsertBlock, Boolean> blockStatus = new HashMap<>();

        for (InsertBlock block : blocks) {
            if (!block.complete || block.tableName.isBlank()) {
                blockStatus.put(block, false);
                if (block.error != null) System.out.println("insert kept in queue : " + block.error);
                continue;
            }

            blocksByTable.computeIfAbsent(block.tableName, key -> new ArrayList<>()).add(block);
        }

        Map<Path, FileBackup> runBackups = new LinkedHashMap<>();

        for (Map.Entry<String, List<InsertBlock>> entry : blocksByTable.entrySet()) {
            try {
                Table table = new Table(entry.getKey());
                List<List<Row>> batches = new ArrayList<>();

                for (InsertBlock block : entry.getValue()) {
                    batches.add(Collections.singletonList(block.row));
                }

                List<Boolean> results = table.insertBlocks(batches, runBackups);
                for (int i = 0; i < entry.getValue().size(); i++) {
                    blockStatus.put(entry.getValue().get(i), results.get(i));
                }
            } catch (Exception e) {
                System.out.println("could not process inserts for table " + entry.getKey() + " : " + e.getMessage());
                for (InsertBlock block : entry.getValue()) blockStatus.put(block, false);
            }
        }

        boolean atLeastOneSucceeded = false;
        StringBuilder remainingQueue = new StringBuilder();

        for (InsertBlock block : blocks) {
            if (Boolean.TRUE.equals(blockStatus.get(block))) {
                atLeastOneSucceeded = true;
            } else {
                remainingQueue.append(block.originalText).append('\n');
            }
        }

        if (!atLeastOneSucceeded) return;

        try {
            writeSingleAtomically(queueFile, remainingQueue.toString().getBytes(CHARSET));
        } catch (IOException e) {
            restoreFiles(runBackups);
            System.out.println("could not update the insert queue; table changes were rolled back : " + e.getMessage());
        }
    }

    private static List<InsertBlock> parseBlocks(List<String> lines) {
        List<InsertBlock> blocks = new ArrayList<>();
        InsertBlock current = null;

        for (String line : lines) {
            String trimmed = line.trim();

            if (trimmed.equals("[")) {
                if (current != null) {
                    current.complete = false;
                    current.error = "a new instruction started before the previous instruction ended";
                    current.originalText = String.join("\n", current.lines);
                    blocks.add(current);
                }

                current = new InsertBlock();
                current.lines.add(line);
                continue;
            }

            if (current == null) continue;
            current.lines.add(line);

            if (containsIgnoreCase(line, "TABLE_NAME:")) {
                current.tableName = extractField(line, "TABLE_NAME:");
            }

            if (containsIgnoreCase(line, "INSTRUCTION_TYPE:")) {
                String type = extractField(line, "INSTRUCTION_TYPE:");
                if (!type.equalsIgnoreCase("INSERT_TO_TABLE"))
                    current.error = "instruction type is not INSERT_TO_TABLE";
            }

            if (containsIgnoreCase(line, "INSTRUCTION:")) {
                String instruction = extractField(line, "INSTRUCTION:");
                if (!instruction.equalsIgnoreCase("INSERT"))
                    current.error = "instruction is not INSERT";
            }

            parseColumnPair(line, current);

            if (trimmed.equals("]")) {
                current.originalText = String.join("\n", current.lines);
                current.complete = current.error == null
                        && !current.tableName.isBlank()
                        && !current.row.columnNames.isEmpty();

                if (!current.complete && current.error == null)
                    current.error = "the insert instruction is incomplete";

                blocks.add(current);
                current = null;
            }
        }

        if (current != null) {
            current.originalText = String.join("\n", current.lines);
            current.complete = false;
            if (current.error == null) current.error = "the insert instruction has no closing bracket";
            blocks.add(current);
        }

        return blocks;
    }

    private static void parseColumnPair(String line, InsertBlock block) {
        int namePosition = indexOfIgnoreCase(line, "COLUMN_NAME:");
        int valuePosition = indexOfIgnoreCase(line, "COLUMN_VALUE:");

        if (namePosition < 0 && valuePosition < 0) return;
        if (namePosition < 0 || valuePosition < 0 || valuePosition < namePosition) {
            block.error = "a COLUMN_NAME must have a matching COLUMN_VALUE";
            return;
        }

        int nameStart = namePosition + "COLUMN_NAME:".length();
        int nameEnd = line.indexOf(',', nameStart);
        if (nameEnd < 0 || nameEnd > valuePosition) nameEnd = valuePosition;

        String columnName = line.substring(nameStart, nameEnd).trim();
        int valueStart = valuePosition + "COLUMN_VALUE:".length();
        String value = line.substring(valueStart).trim();

        int nextColumn = indexOfIgnoreCase(value, ",COLUMN_NAME:");
        if (nextColumn >= 0) value = value.substring(0, nextColumn).trim();

        while (value.endsWith(",")) value = value.substring(0, value.length() - 1).trim();

        if (columnName.isBlank() || value.isEmpty()) {
            block.error = "a column name or column value is empty";
            return;
        }

        block.row.columnNames.add(columnName);
        block.row.rowValues.add(value);
    }

    private static String extractField(String line, String key) {
        int start = indexOfIgnoreCase(line, key);
        if (start < 0) return "";
        start += key.length();

        int end = line.indexOf(',', start);
        if (end < 0) end = line.indexOf(']', start);
        if (end < 0) end = line.length();

        return line.substring(start, end).trim();
    }

    private static boolean containsIgnoreCase(String value, String target) {
        return indexOfIgnoreCase(value, target) >= 0;
    }

    private static int indexOfIgnoreCase(String value, String target) {
        return value.toLowerCase(Locale.ROOT).indexOf(target.toLowerCase(Locale.ROOT));
    }

    private static String stripBackticks(String value) {
        if (value != null && value.length() >= 2 && value.startsWith("`") && value.endsWith("`"))
            return value.substring(1, value.length() - 1);
        return value;
    }

    private static void writeSingleAtomically(Path path, byte[] content) throws IOException {
        Map<Path, byte[]> update = new LinkedHashMap<>();
        update.put(path, content);
        writeBatchAtomically(update, null);
    }

    private static void writeBatchAtomically(Map<Path, byte[]> updates,
                                             Map<Path, FileBackup> runBackups) throws IOException {
        writeBatchAtomically(updates, Collections.emptyMap(), runBackups);
    }

    private static void writeBatchAtomically(Map<Path, byte[]> replacements,
                                             Map<Path, byte[]> appends,
                                             Map<Path, FileBackup> runBackups) throws IOException {
        Map<Path, FileBackup> localBackups = new LinkedHashMap<>();
        Map<Path, Path> temporaryFiles = new LinkedHashMap<>();

        try {
            for (Map.Entry<Path, byte[]> entry : replacements.entrySet()) {
                Path target = entry.getKey();
                if (appends.containsKey(target))
                    throw new IOException("the same file cannot be replaced and appended in one batch");

                Path parent = target.getParent();
                if (parent != null) Files.createDirectories(parent);

                FileBackup backup = FileBackup.capture(target);
                localBackups.put(target, backup);
                if (runBackups != null) runBackups.putIfAbsent(target, backup);

                Path temporary = Files.createTempFile(parent, "jali", ".tmp");
                Files.write(temporary, entry.getValue(), StandardOpenOption.TRUNCATE_EXISTING);
                temporaryFiles.put(target, temporary);
            }

            for (Map.Entry<Path, byte[]> entry : appends.entrySet()) {
                Path target = entry.getKey();
                Path parent = target.getParent();
                if (parent != null) Files.createDirectories(parent);

                FileBackup backup = FileBackup.captureForAppend(target);
                localBackups.put(target, backup);
                if (runBackups != null) runBackups.putIfAbsent(target, backup);
            }

            for (Map.Entry<Path, Path> entry : temporaryFiles.entrySet())
                moveReplacing(entry.getValue(), entry.getKey());

            for (Map.Entry<Path, byte[]> entry : appends.entrySet()) {
                Files.write(entry.getKey(), entry.getValue(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException e) {
            restoreFiles(localBackups);
            throw e;
        } finally {
            for (Path temporary : temporaryFiles.values()) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void restoreFiles(Map<Path, FileBackup> backups) {
        for (Map.Entry<Path, FileBackup> entry : backups.entrySet()) {
            Path path = entry.getKey();
            FileBackup backup = entry.getValue();

            try {
                if (!backup.existed) {
                    Files.deleteIfExists(path);
                } else if (backup.appendOnly) {
                    try (java.nio.channels.SeekableByteChannel channel = Files.newByteChannel(
                            path, StandardOpenOption.WRITE)) {
                        channel.truncate(backup.originalSize);
                    }
                } else {
                    Path parent = path.getParent();
                    if (parent != null) Files.createDirectories(parent);
                    Files.write(path, backup.content,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.TRUNCATE_EXISTING,
                            StandardOpenOption.WRITE);
                }
            } catch (IOException e) {
                System.out.println("could not restore " + path + " : " + e.getMessage());
            }
        }
    }

    private static class FileBackup {
        private final boolean existed;
        private final byte[] content;
        private final boolean appendOnly;
        private final long originalSize;

        private FileBackup(boolean existed, byte[] content, boolean appendOnly, long originalSize) {
            this.existed = existed;
            this.content = content;
            this.appendOnly = appendOnly;
            this.originalSize = originalSize;
        }

        private static FileBackup capture(Path path) throws IOException {
            if (!Files.exists(path)) return new FileBackup(false, new byte[0], false, 0);
            return new FileBackup(true, Files.readAllBytes(path), false, 0);
        }

        private static FileBackup captureForAppend(Path path) throws IOException {
            if (!Files.exists(path)) return new FileBackup(false, new byte[0], true, 0);
            return new FileBackup(true, new byte[0], true, Files.size(path));
        }
    }

    private static class UniqueAddition {
        private final String columnName;
        private final String hash;
        private final String value;

        private UniqueAddition(String columnName, String hash, String value) {
            this.columnName = columnName;
            this.hash = hash;
            this.value = value;
        }
    }

    private static class InsertBlock {
        private String tableName = "";
        private final Row row = new Row();
        private final List<String> lines = new ArrayList<>();
        private String originalText = "";
        private String error;
        private boolean complete;
    }

    public static class Row {
        private final ArrayList<String> columnNames = new ArrayList<>();
        private final ArrayList<String> rowValues = new ArrayList<>();

        public Row() {
        }
    }

    public static class Table {
        private final String tableName;
        private final ArrayList<Column> columns;
        private final Path tablePath;
        private final int rowTotalBytes;
        private final Map<String, Map<String, List<String>>> uniqueHashIndexes = new LinkedHashMap<>();
        private final Map<String, Long> numericIndexes = new LinkedHashMap<>();

        public Table(String tableName, boolean search) throws Exception {
            this(tableName);
        }

        public Table(String tableName) throws Exception {
            this.tableName = tableName;

            Path tablesRoot = Paths.get(JaliWebEngine.selectedDB)
                    .toAbsolutePath()
                    .normalize()
                    .resolve("tables")
                    .normalize();

            this.tablePath = tablesRoot.resolve(tableName).normalize();
            if (!tablePath.startsWith(tablesRoot)) throw new Exception("invalid table name");

            this.columns = Column.loadTableColumn(tableName);
            if (columns.isEmpty()) throw new Exception("the given table was not found or its properties could not be loaded");

            validateColumns();
            this.rowTotalBytes = loadRowTotalBytes();
            loadUniqueMaps();
            loadNumericIndexes();
        }

        private void validateColumns() throws Exception {
            List<String> names = new ArrayList<>();
            int calculatedBytes = 0;

            for (Column column : columns) {
                if (column.columnName == null || column.columnName.isBlank())
                    throw new Exception("a column has no name in Properties.txt");
                if (column.type == null)
                    throw new Exception("unknown data type for column " + column.columnName);
                if (column.byteSize <= 0)
                    throw new Exception("invalid dedicated byte count for column " + column.columnName);

                String normalizedName = column.columnName.toLowerCase(Locale.ROOT);
                if (names.contains(normalizedName))
                    throw new Exception("duplicate column name in Properties.txt : " + column.columnName);

                names.add(normalizedName);
                calculatedBytes += column.byteSize;
            }

            calculatedBytes += columns.size() - 1;
            int configuredBytes = readConfiguredRowBytes();

            if (configuredBytes > 0 && configuredBytes != calculatedBytes)
                throw new Exception("each_row_total_bytes is " + configuredBytes
                        + " but the column layout requires " + calculatedBytes);
        }

        private int readConfiguredRowBytes() throws Exception {
            Path properties = tablePath.resolve("Properties.txt");
            if (!Files.exists(properties)) throw new Exception("Properties.txt could not be found");

            for (String line : Files.readAllLines(properties, CHARSET)) {
                if (line.toLowerCase(Locale.ROOT).startsWith("each_row_total_bytes:")) {
                    int separator = line.indexOf(':');
                    String value = line.substring(separator + 1).replace(";", "").trim();
                    return Integer.parseInt(value);
                }
            }

            return 0;
        }

        private int loadRowTotalBytes() throws Exception {
            int total = 0;
            for (Column column : columns) total += column.byteSize;
            return total + columns.size() - 1;
        }

        private void loadUniqueMaps() throws Exception {
            Path indexFolder = tablePath.resolve("indexes");
            Files.createDirectories(indexFolder);

            for (Column column : columns) {
                if (!isUniqueColumn(column)) continue;

                Path file = indexFolder.resolve("uniquenessMap_" + column.columnName + ".txt");
                Map<String, List<String>> hashIndex = new HashMap<>();

                if (Files.exists(file)) {
                    for (String line : Files.readAllLines(file, CHARSET)) {
                        if (line.isEmpty()) continue;

                        int separator = line.lastIndexOf(' ');
                        String value = separator < 0 ? line : line.substring(0, separator);
                        String hash = HashingString.sha256Hex(value);
                        hashIndex.computeIfAbsent(hash, key -> new ArrayList<>()).add(value);
                    }
                }

                uniqueHashIndexes.put(column.columnName, hashIndex);
            }
        }

        private void loadNumericIndexes() throws Exception {
            Path indexFolder = tablePath.resolve("indexes");
            Files.createDirectories(indexFolder);

            for (Column column : columns) {
                if (!isGeneratedColumn(column)) continue;

                Path file = indexFolder.resolve("numericIndex_" + column.columnName + ".txt");
                long currentIndex = 0;

                if (Files.exists(file)) {
                    for (String line : Files.readAllLines(file, CHARSET)) {
                        Matcher matcher = Pattern.compile("current_index\\s*:\\s*(-?\\d+)", Pattern.CASE_INSENSITIVE)
                                .matcher(line);
                        if (matcher.find()) {
                            currentIndex = Long.parseLong(matcher.group(1));
                            break;
                        }
                    }
                }

                numericIndexes.put(column.columnName, currentIndex);
            }
        }

        private boolean isUniqueColumn(Column column) {
            return column.constraint.contains(DBConstraintTypesEnum.Unique)
                    || column.constraint.contains(DBConstraintTypesEnum.PrimaryKey);
        }

        private boolean isGeneratedColumn(Column column) {
            return column.constraint.contains(DBConstraintTypesEnum.PrimaryKey)
                    || column.constraint.contains(DBConstraintTypesEnum.AutoIncrement);
        }

        public List<Boolean> insertBlocks(List<List<Row>> blockRowsList) {
            return insertBlocks(blockRowsList, new LinkedHashMap<>());
        }

        private List<Boolean> insertBlocks(List<List<Row>> blockRowsList,
                                           Map<Path, FileBackup> runBackups) {
            List<Boolean> results = new ArrayList<>();
            StringBuilder appendableData = new StringBuilder();
            StringBuilder appendableIndex = new StringBuilder();
            Map<String, Long> originalNumericIndexes = new LinkedHashMap<>(numericIndexes);
            List<UniqueAddition> allUniqueAdditions = new ArrayList<>();
            List<String> numericColumnNames = new ArrayList<>(numericIndexes.keySet());

            long rowNumber;
            long offset;
            long recordBytes = (long) rowTotalBytes + 1L;
            Path dataFile = tablePath.resolve("Data.txt");
            Path indexMapFile = tablePath.resolve("indexes").resolve("indexMap.txt");
            StringBuilder indexPrefix = new StringBuilder();

            try {
                long dataSize = Files.exists(dataFile) ? Files.size(dataFile) : 0;
                if (dataSize % recordBytes != 0)
                    throw new Exception("Data.txt does not match the fixed row size in Properties.txt");

                rowNumber = dataSize / recordBytes;
                offset = dataSize;

                if (dataSize > 0 && !fileEndsWithNewline(dataFile))
                    throw new Exception("Data.txt does not end with a newline");

                long indexedRows = Files.exists(indexMapFile) ? countNonEmptyLines(indexMapFile) : 0;
                if (indexedRows == 0 && rowNumber > 0) {
                    for (long i = 0; i < rowNumber; i++)
                        indexPrefix.append(i).append(' ').append(i * recordBytes).append('\n');
                } else if (indexedRows != rowNumber) {
                    throw new Exception("indexMap.txt row count does not match Data.txt");
                } else if (Files.exists(indexMapFile) && Files.size(indexMapFile) > 0
                        && !fileEndsWithNewline(indexMapFile)) {
                    indexPrefix.append('\n');
                }
            } catch (Exception e) {
                System.out.println("insert batch could not be prepared for " + tableName + " : " + e.getMessage());
                for (int i = 0; i < blockRowsList.size(); i++) results.add(false);
                return results;
            }

            for (List<Row> rows : blockRowsList) {
                int dataLengthBeforeBlock = appendableData.length();
                int indexLengthBeforeBlock = appendableIndex.length();
                long rowNumberBeforeBlock = rowNumber;
                long offsetBeforeBlock = offset;
                long[] numericBackup = new long[numericColumnNames.size()];
                for (int i = 0; i < numericColumnNames.size(); i++)
                    numericBackup[i] = numericIndexes.get(numericColumnNames.get(i));
                int uniqueAdditionsStart = allUniqueAdditions.size();

                try {
                    if (rows == null || rows.isEmpty())
                        throw new Exception("insert instruction contains no rows");

                    for (Row row : rows) {
                        String rowString = buildRowString(row, allUniqueAdditions);
                        appendableData.append(rowString).append('\n');
                        appendableIndex.append(rowNumber).append(' ').append(offset).append('\n');
                        rowNumber++;
                        offset += recordBytes;
                    }

                    results.add(true);
                } catch (Exception e) {
                    appendableData.setLength(dataLengthBeforeBlock);
                    appendableIndex.setLength(indexLengthBeforeBlock);
                    rowNumber = rowNumberBeforeBlock;
                    offset = offsetBeforeBlock;
                    for (int i = 0; i < numericColumnNames.size(); i++)
                        numericIndexes.put(numericColumnNames.get(i), numericBackup[i]);
                    rollbackUniqueAdditions(allUniqueAdditions.subList(
                            uniqueAdditionsStart, allUniqueAdditions.size()));
                    allUniqueAdditions.subList(uniqueAdditionsStart, allUniqueAdditions.size()).clear();
                    System.out.println("insert kept in queue for " + tableName + " : " + e.getMessage());
                    results.add(false);
                }
            }

            if (appendableData.length() == 0) return results;

            try {
                Map<Path, byte[]> appends = new LinkedHashMap<>();
                appends.put(dataFile, appendableData.toString().getBytes(CHARSET));
                appends.put(indexMapFile,
                        (indexPrefix.toString() + appendableIndex).getBytes(CHARSET));

                Map<String, StringBuilder> uniqueMapAppends = new LinkedHashMap<>();
                for (UniqueAddition addition : allUniqueAdditions) {
                    uniqueMapAppends.computeIfAbsent(addition.columnName, key -> new StringBuilder())
                            .append(addition.value).append(' ').append(addition.hash).append('\n');
                }

                for (Map.Entry<String, StringBuilder> entry : uniqueMapAppends.entrySet()) {
                    Path file = tablePath.resolve("indexes")
                            .resolve("uniquenessMap_" + entry.getKey() + ".txt");
                    StringBuilder content = entry.getValue();
                    if (Files.exists(file) && Files.size(file) > 0 && !fileEndsWithNewline(file))
                        content.insert(0, '\n');
                    appends.put(file, content.toString().getBytes(CHARSET));
                }

                Map<Path, byte[]> replacements = new LinkedHashMap<>();
                for (Map.Entry<String, Long> entry : numericIndexes.entrySet()) {
                    Path file = tablePath.resolve("indexes")
                            .resolve("numericIndex_" + entry.getKey() + ".txt");
                    replacements.put(file, ("current_index:" + entry.getValue() + ";\n").getBytes(CHARSET));
                }

                writeBatchAtomically(replacements, appends, runBackups);
            } catch (Exception e) {
                numericIndexes.clear();
                numericIndexes.putAll(originalNumericIndexes);
                rollbackUniqueAdditions(allUniqueAdditions);

                for (int i = 0; i < results.size(); i++) {
                    if (results.get(i)) results.set(i, false);
                }

                System.out.println("insert batch was not committed for " + tableName + " : " + e.getMessage());
            }

            return results;
        }

        private long countNonEmptyLines(Path file) throws IOException {
            if (!Files.exists(file)) return 0;
            try (java.util.stream.Stream<String> lines = Files.lines(file, CHARSET)) {
                return lines.filter(line -> !line.isBlank()).count();
            }
        }

        private boolean fileEndsWithNewline(Path file) throws IOException {
            try (RandomAccessFile randomAccessFile = new RandomAccessFile(file.toFile(), "r")) {
                long length = randomAccessFile.length();
                if (length == 0) return true;
                randomAccessFile.seek(length - 1);
                return randomAccessFile.read() == '\n';
            }
        }

        private void rollbackUniqueAdditions(List<UniqueAddition> additions) {
            for (int i = additions.size() - 1; i >= 0; i--) {
                UniqueAddition addition = additions.get(i);
                Map<String, List<String>> hashIndex = uniqueHashIndexes.get(addition.columnName);
                if (hashIndex == null) continue;

                List<String> values = hashIndex.get(addition.hash);
                if (values == null) continue;

                values.remove(addition.value);
                if (values.isEmpty()) hashIndex.remove(addition.hash);
            }
        }

        private String buildRowString(Row row, List<UniqueAddition> uniqueAdditions) throws Exception {
            Map<String, String> suppliedValues = new LinkedHashMap<>();

            for (int i = 0; i < row.columnNames.size(); i++) {
                String columnName = row.columnNames.get(i);
                String key = columnName.toLowerCase(Locale.ROOT);

                if (suppliedValues.containsKey(key))
                    throw new Exception("column " + columnName + " was supplied more than once");

                if (findColumn(columnName) == null)
                    throw new Exception("unknown column " + columnName + " in table " + tableName);

                suppliedValues.put(key, row.rowValues.get(i));
            }

            StringBuilder rowBuilder = new StringBuilder();
            int constructedBytes = 0;

            for (int i = 0; i < columns.size(); i++) {
                Column column = columns.get(i);
                String value = resolveValue(column, suppliedValues, uniqueAdditions);
                int valueBytes = value.getBytes(CHARSET).length;

                if (valueBytes > column.byteSize)
                    throw new Exception("value for column " + column.columnName + " exceeds its dedicated bytes");

                rowBuilder.append(value);
                for (int j = valueBytes; j < column.byteSize; j++) rowBuilder.append(' ');
                constructedBytes += column.byteSize;
                if (i < columns.size() - 1) {
                    rowBuilder.append(' ');
                    constructedBytes++;
                }
            }

            if (constructedBytes != rowTotalBytes)
                throw new Exception("row layout does not match each_row_total_bytes");

            return rowBuilder.toString();
        }

        private Column findColumn(String columnName) {
            for (Column column : columns) {
                if (column.columnName.equalsIgnoreCase(columnName)) return column;
            }
            return null;
        }

        private String resolveValue(Column column, Map<String, String> suppliedValues,
                                    List<UniqueAddition> uniqueAdditions) throws Exception {
            String key = column.columnName.toLowerCase(Locale.ROOT);
            boolean supplied = suppliedValues.containsKey(key);

            if (isGeneratedColumn(column)) {
                if (supplied)
                    throw new Exception("you cannot provide a value for generated column " + column.columnName);

                long nextValue = numericIndexes.getOrDefault(column.columnName, 0L) + 1L;
                String generatedValue = String.valueOf(nextValue);

                if (!canFitValue(generatedValue, generatedValue, column.type))
                    throw new Exception("generated value does not fit the data type of " + column.columnName);

                numericIndexes.put(column.columnName, nextValue);
                if (isUniqueColumn(column))
                    checkAndRegisterUnique(column, generatedValue, uniqueAdditions);
                return generatedValue;
            }

            if (!supplied) {
                if (column.constraint.contains(DBConstraintTypesEnum.NotNull))
                    throw new Exception("you did not provide a value for NOT NULL column " + column.columnName);
                return "NULL";
            }

            String rawValue = suppliedValues.get(key);
            String value = stripBackticks(rawValue);

            if (value == null) throw new Exception("null value received for " + column.columnName);
            if (value.contains("\n") || value.contains("\r"))
                throw new Exception("line breaks are not allowed in column values");

            boolean isQuoted = rawValue.startsWith("`") && rawValue.endsWith("`");
            boolean isNull = !isQuoted && value.equalsIgnoreCase("NULL");
            if (isNull && column.constraint.contains(DBConstraintTypesEnum.NotNull))
                throw new Exception("column " + column.columnName + " cannot be NULL");

            if (!canFitValue(rawValue, value, column.type))
                throw new Exception("the value for column " + column.columnName + " does not fit its data type");

            if (isUniqueColumn(column) && !isNull)
                checkAndRegisterUnique(column, value, uniqueAdditions);

            return value;
        }

        private boolean canFitValue(String rawValue, String value, DBDataTypeEnum type) {
            if (type == null || value == null) return false;
            boolean isQuoted = rawValue != null && rawValue.length() >= 2
                    && rawValue.startsWith("`") && rawValue.endsWith("`");
            if (!isQuoted && value.equalsIgnoreCase("NULL")) return true;

            if (type == DBDataTypeEnum.String)
                return rawValue != null && rawValue.length() >= 2
                        && rawValue.startsWith("`") && rawValue.endsWith("`");

            if (rawValue != null && rawValue.contains("`")) return false;

            try {
                switch (type) {
                    case Int:
                        Integer.parseInt(value);
                        return value.matches("[+-]?\\d+");
                    case Numeric:
                        return value.matches("[+-]?\\d+");
                    case Decimal:
                        return value.matches("[+-]?\\d+(?:\\.\\d+)?");
                    case Float:
                        return value.contains(".") && Float.isFinite(Float.parseFloat(value));
                    case Boolean:
                        return value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false");
                    case Date:
                        if (!value.matches("\\d{4}/\\d{2}/\\d{2}")) return false;
                        LocalDate.parse(value, DateTimeFormatter.ofPattern("uuuu/MM/dd").withResolverStyle(ResolverStyle.STRICT));
                        return true;
                    case Time:
                        if (!value.matches("\\d{2}:\\d{2}:\\d{2}")) return false;
                        LocalTime.parse(value, DateTimeFormatter.ofPattern("HH:mm:ss"));
                        return true;
                    case DateTime:
                        if (!value.matches("\\d{4}/\\d{2}/\\d{2}-\\d{2}:\\d{2}:\\d{2}")) return false;
                        LocalDateTime.parse(value,
                                DateTimeFormatter.ofPattern("uuuu/MM/dd-HH:mm:ss").withResolverStyle(ResolverStyle.STRICT));
                        return true;
                    default:
                        return false;
                }
            } catch (Exception e) {
                return false;
            }
        }

        private void checkAndRegisterUnique(Column column, String value,
                                            List<UniqueAddition> uniqueAdditions) throws Exception {
            Map<String, List<String>> hashIndex = uniqueHashIndexes.computeIfAbsent(
                    column.columnName, key -> new HashMap<>());
            String hash = HashingString.sha256Hex(value);
            List<String> matchingValues = hashIndex.get(hash);

            if (matchingValues != null) {
                for (String storedValue : matchingValues) {
                    if (storedValue.equals(value))
                        throw new Exception("the value " + value
                                + " already exists in unique column " + column.columnName);
                }
            }

            hashIndex.computeIfAbsent(hash, key -> new ArrayList<>()).add(value);
            uniqueAdditions.add(new UniqueAddition(column.columnName, hash, value));
        }
    }

    public static class Column {
        private String columnName;
        private DBDataTypeEnum type;
        private final ArrayList<DBConstraintTypesEnum> constraint = new ArrayList<>();
        private int byteSize;

        private Column() {
        }

        public static ArrayList<Column> loadTableColumn(String tableName) {
            ArrayList<Column> tableColumns = new ArrayList<>();
            Path tableProperties = Paths.get(JaliWebEngine.selectedDB)
                    .resolve("tables")
                    .resolve(tableName)
                    .resolve("Properties.txt");

            if (!Files.exists(tableProperties)) return tableColumns;

            try {
                List<String> lines = Files.readAllLines(tableProperties, CHARSET);
                Column current = null;

                for (String line : lines) {
                    String lower = line.toLowerCase(Locale.ROOT).trim();
                    if (lower.equals("[") || lower.equals("]")) continue;

                    if (lower.startsWith("column_name:")) {
                        if (current != null) tableColumns.add(current);
                        current = new Column();
                        current.columnName = field(line, "column_name:");
                    } else if (current != null && lower.startsWith("column_data_type:")) {
                        current.type = resolveType(field(line, "column_data_type:"));
                    } else if (current != null && lower.startsWith("column_dedicated_bytes:")) {
                        current.byteSize = Integer.parseInt(field(line, "column_dedicated_bytes:"));
                    } else if (current != null && lower.startsWith("column_constraint_list:")) {
                        DBConstraintTypesEnum constraint = resolveConstraint(field(line, "column_constraint_list:"));
                        if (constraint != null && !current.constraint.contains(constraint))
                            current.constraint.add(constraint);
                    }
                }

                if (current != null) tableColumns.add(current);
            } catch (Exception e) {
                System.out.println("there was a problem loading the table for insertion : " + e.getMessage());
                tableColumns.clear();
            }

            return tableColumns;
        }

        private static DBDataTypeEnum resolveType(String name) {
            if (name == null) return null;
            for (DBDataTypeEnum type : DBDataTypeEnum.values()) {
                if (type.name().equalsIgnoreCase(name) || type.nameInDB.equalsIgnoreCase(name))
                    return type;
            }
            return null;
        }

        private static DBConstraintTypesEnum resolveConstraint(String name) {
            if (name == null) return null;
            String normalized = name.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);

            for (DBConstraintTypesEnum constraint : DBConstraintTypesEnum.values()) {
                String enumName = constraint.name().replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
                if (enumName.equals(normalized)) return constraint;
            }

            return null;
        }

        private static String field(String line, String key) {
            int start = indexOfIgnoreCase(line, key);
            if (start < 0) return "";
            start += key.length();
            int end = line.indexOf(';', start);
            if (end < 0) end = line.length();
            return line.substring(start, end).trim();
        }
    }
}
