package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class InsertInstruction {

    /* ------------------------------------------------------------------ */
    /*  Constants                                                          */
    /* ------------------------------------------------------------------ */
    private static final int  ROWS_PER_PAGE = 1000;
    private static final long NULL_LONG     = Long.MIN_VALUE;
    private static final double NULL_DOUBLE = Double.NaN;

    private static final Pattern STRING_TYPE = Pattern.compile(
            "^string\\s*\\(\\s*(\\d+)\\s*\\)$", Pattern.CASE_INSENSITIVE);

    private static final Pattern PROPERTY_LINE = Pattern.compile(
            "^\\s*column::(\\d+)\\s*;\\s*name::([^;]+)\\s*;\\s*variableType::([^;]+)\\s*;\\s*properties::\\[(.*)\\]\\s*;?\\s*$");

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    /* ------------------------------------------------------------------ */
    /*  Token / Reader                                                     */
    /* ------------------------------------------------------------------ */
    private static final class Token {
        final String raw;
        final boolean quoted;

        Token(String raw, boolean quoted) {
            this.raw = raw;
            this.quoted = quoted;
        }

        @Override public String toString() { return raw; }
    }

    private static final class Reader {
        private final String s;
        private int pos = 0;

        Reader(String s) { this.s = s; }

        int  position()      { return pos; }
        void position(int p) { pos = p; }

        void skipSpaces() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        char peek() { return pos < s.length() ? s.charAt(pos) : '\0'; }

        boolean match(char c) { return pos < s.length() && s.charAt(pos) == c; }

        void expect(char c) {
            skipSpaces();
            if (!match(c)) {
                throw new IllegalArgumentException(
                        "expected '" + c + "' at position " + pos +
                        " but found " + (pos < s.length()
                                ? "'" + s.charAt(pos) + "'" : "end of input"));
            }
            pos++;
        }

        boolean hasMore() { skipSpaces(); return pos < s.length(); }

        boolean tryKeyword(String kw) {
            skipSpaces();
            int end = pos + kw.length();
            if (end > s.length()) return false;
            if (!s.regionMatches(true, pos, kw, 0, kw.length())) return false;
            if (end < s.length()) {
                char after = s.charAt(end);
                if (Character.isLetterOrDigit(after) || after == '_') return false;
            }
            pos = end;
            return true;
        }

        String readIdentifier() {
            skipSpaces();
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '$') pos++;
                else break;
            }
            return s.substring(start, pos);
        }

        Token readValue() {
            skipSpaces();
            char c = peek();

            if (c == '"' || c == '\'') {
                char quote = c;
                int start = pos++;
                while (pos < s.length()) {
                    char ch = s.charAt(pos);
                    if (ch == '\\' && pos + 1 < s.length()) { pos += 2; continue; }
                    if (ch == quote) { pos++; break; }
                    pos++;
                }
                return new Token(s.substring(start, pos), true);
            }

            int start = pos;
            while (pos < s.length()) {
                char ch = s.charAt(pos);
                if (Character.isWhitespace(ch) || ch == ',' || ch == ')' || ch == '(') break;
                pos++;
            }
            return new Token(s.substring(start, pos), false);
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Table column description (loaded from _properties.txt)             */
    /* ------------------------------------------------------------------ */
    private static final class TableColumnInfo {
        String name;
        String variableType;
        List<String> properties = new ArrayList<>();

        boolean notNull;
        boolean unique;
        boolean autoIncrement;
        boolean primaryKey;
        String  checkExpression;

        int byteSize;
        int fieldOffset;
    }

    /* ------------------------------------------------------------------ */
    /*  Table context                                                      */
    /* ------------------------------------------------------------------ */
    private static final class PageMapEntry {
        long startByte;
        long endByte;
        long rows;
        String firstKey = "";
        String lastKey  = "";
    }

    private static final class TableContext {
        String tableName;
        Path tableDir;
        Path propertiesFile;
        Path dataFile;
        Path indexesDir;
        Path uniquesDir;
        Path pkIndexFile;
        Path pkHashFile;
        Path pageMapFile;

        List<TableColumnInfo> columns = new ArrayList<>();
        TableColumnInfo pkColumn;

        long lastAutoIncrement;
        long rowCount;
        int  rowBytes;

        TableColumnInfo findColumn(String name) {
            for (TableColumnInfo c : columns) {
                if (c.name.equalsIgnoreCase(name)) return c;
            }
            return null;
        }

        Path uniqueFile(TableColumnInfo col) {
            return uniquesDir.resolve(col.name + "_unique.hash");
        }

        static TableContext load(String tableName) throws IOException {
            TableContext ctx = new TableContext();
            ctx.tableName      = tableName;
            ctx.tableDir       = Paths.get("tablesFolder", tableName);
            ctx.propertiesFile = ctx.tableDir.resolve(tableName + "_properties.txt");
            ctx.dataFile       = ctx.tableDir.resolve(tableName + "_data.txt");
            ctx.indexesDir     = ctx.tableDir.resolve("indexes");
            ctx.uniquesDir     = ctx.tableDir.resolve("uniques");
            ctx.pkIndexFile    = ctx.indexesDir.resolve(tableName + "_primaryKeyIndex.txt");
            ctx.pkHashFile     = ctx.indexesDir.resolve(tableName + "_primaryKey.hash");
            ctx.pageMapFile    = ctx.indexesDir.resolve(tableName + "_pageMap.txt");

            if (!Files.isDirectory(ctx.tableDir) || !Files.exists(ctx.propertiesFile)) {
                System.out.println("the table " + tableName
                        + " either doesn't Exist OR it's properties file is missing");
                return null;
            }

            Files.createDirectories(ctx.indexesDir);
            Files.createDirectories(ctx.uniquesDir);

            /* migrate the old primary-key index if it lives next to the properties */
            Path oldPkIndex = ctx.tableDir.resolve(tableName + "_primaryKeyIndex.txt");
            if (!Files.exists(ctx.pkIndexFile) && Files.exists(oldPkIndex)) {
                Files.copy(oldPkIndex, ctx.pkIndexFile, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!Files.exists(ctx.pkIndexFile)) {
                Files.write(ctx.pkIndexFile,
                        ("currentIndex:0;\nlastAutoIncrement:0;\nrowCount:0;\n")
                                .getBytes(StandardCharsets.UTF_8));
            }
            if (!Files.exists(ctx.dataFile)) Files.createFile(ctx.dataFile);

            ctx.columns = parseColumns(ctx.propertiesFile);
            if (ctx.columns.isEmpty()) {
                System.out.println("table '" + tableName + "' has no column definitions");
                return null;
            }

            int offset = 0;
            for (TableColumnInfo c : ctx.columns) {
                c.fieldOffset = offset;
                offset += c.byteSize;
            }
            ctx.rowBytes = offset;

            for (TableColumnInfo c : ctx.columns) if (c.primaryKey)   { ctx.pkColumn = c; break; }
            if (ctx.pkColumn == null)
                for (TableColumnInfo c : ctx.columns) if (c.autoIncrement) { ctx.pkColumn = c; break; }

            long currentIndex = 0;
            long lastAuto     = 0;
            long rowCount     = 0;
            int  eachRowBytes = ctx.rowBytes;

            for (String line : Files.readAllLines(ctx.pkIndexFile)) {
                line = line.trim();
                if (line.isEmpty()) continue;
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String k = line.substring(0, colon).trim();
                String v = line.substring(colon + 1).replace(";", "").trim();
                try {
                    switch (k) {
                        case "currentIndex":      currentIndex = Long.parseLong(v); break;
                        case "lastAutoIncrement": lastAuto     = Long.parseLong(v); break;
                        case "rowCount":          rowCount     = Long.parseLong(v); break;
                        case "each_row_bytes":    eachRowBytes = Integer.parseInt(v); break;
                        default: break;
                    }
                } catch (NumberFormatException ignore) { }
            }
            if (lastAuto == 0 && currentIndex > 0) lastAuto = currentIndex;

            long fileSize = Files.size(ctx.dataFile);
            long inferred = ctx.rowBytes > 0 ? fileSize / ctx.rowBytes : 0;
            if (rowCount < inferred) rowCount = inferred;

            ctx.lastAutoIncrement = lastAuto;
            ctx.rowCount          = rowCount;

            if (eachRowBytes != ctx.rowBytes) {
                System.out.println("warning: each_row_bytes in the index (" + eachRowBytes
                        + ") does not match the column definitions (" + ctx.rowBytes
                        + "); using the column definitions");
            }
            return ctx;
        }

        private static List<TableColumnInfo> parseColumns(Path propertiesFile) throws IOException {
            List<TableColumnInfo> cols = new ArrayList<>();
            for (String raw : Files.readAllLines(propertiesFile)) {
                String line = raw.trim();
                if (line.isEmpty()) continue;
                Matcher m = PROPERTY_LINE.matcher(line);
                if (!m.matches()) {
                    System.out.println("warning: could not parse table property line : " + line);
                    continue;
                }
                TableColumnInfo col = new TableColumnInfo();
                col.name         = m.group(2).trim();
                col.variableType = m.group(3).trim();
                col.byteSize     = byteSizeOf(col.variableType);
                if (col.byteSize <= 0) {
                    System.out.println("warning: unknown variable type '" + col.variableType
                            + "' for column '" + col.name + "', defaulting to 255 bytes");
                    col.byteSize = 255;
                }

                String props = m.group(4).trim();
                if (!props.isEmpty()) {
                    for (String p : splitTopLevel(props, ',')) {
                        String prop = p.trim();
                        if (prop.isEmpty()) continue;
                        col.properties.add(prop);
                        String low = prop.toLowerCase(Locale.ROOT);
                        if (low.equals("not null"))            col.notNull       = true;
                        else if (low.equals("unique"))         col.unique        = true;
                        else if (low.equals("auto increment")) col.autoIncrement = true;
                        else if (low.equals("primary key"))    col.primaryKey    = true;
                        else if (low.startsWith("check")) {
                            int open  = prop.indexOf('(');
                            int close = prop.lastIndexOf(')');
                            if (open >= 0 && close > open) {
                                col.checkExpression = prop.substring(open + 1, close).trim();
                            } else {
                                System.out.println("warning: malformed CHECK property on column '"
                                        + col.name + "' : " + prop);
                            }
                        }
                    }
                }
                cols.add(col);
            }
            return cols;
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Entry point                                                        */
    /* ------------------------------------------------------------------ */
    public static boolean insertInstructionFamily(String commandInp) {

        if (commandInp == null) return false;
        String input = commandInp.trim();
        if (input.isEmpty()) return false;

        Reader r = new Reader(input);

        try {
            if (!r.tryKeyword("insert")) return false;
            if (!r.tryKeyword("into"))   return false;

            String tableName = r.readIdentifier();
            if (tableName.isEmpty()) {
                System.out.println("insert syntax error: missing table name");
                return true;
            }

            List<String> columnList = new ArrayList<>();
            List<Token>  valueList  = new ArrayList<>();

            r.skipSpaces();
            if (r.match('(')) {
                r.expect('(');
                while (true) {
                    String col = r.readIdentifier();
                    if (col.isEmpty()) {
                        throw new IllegalArgumentException("expected a column name inside '(...)'");
                    }
                    columnList.add(col);
                    r.skipSpaces();
                    if (r.match(',')) { r.expect(','); continue; }
                    break;
                }
                r.expect(')');
            } else {
                while (true) {
                    r.skipSpaces();
                    if (!r.hasMore()) break;
                    int save = r.position();
                    boolean isValues = r.tryKeyword("values");
                    r.position(save);
                    if (isValues) break;
                    String col = r.readIdentifier();
                    if (col.isEmpty()) break;
                    columnList.add(col);
                }
            }

            if (!r.tryKeyword("values")) {
                System.out.println("insert syntax error: missing 'values' keyword");
                return true;
            }

            r.skipSpaces();
            if (r.match('(')) {
                r.expect('(');
                while (true) {
                    Token v = r.readValue();
                    if (v.raw.isEmpty()) {
                        throw new IllegalArgumentException("expected a value inside '(...)'");
                    }
                    valueList.add(v);
                    r.skipSpaces();
                    if (r.match(',')) { r.expect(','); continue; }
                    break;
                }
                r.expect(')');
            } else {
                while (true) {
                    r.skipSpaces();
                    if (!r.hasMore()) break;
                    Token v = r.readValue();
                    if (v.raw.isEmpty()) break;
                    valueList.add(v);
                }
            }

            if (columnList.isEmpty()) {
                System.out.println("insert syntax error: no column list provided");
                return true;
            }

            if (columnList.size() != valueList.size()) {
                System.out.println("table name : " + tableName);
                for (String c : columnList) System.out.println("column : " + c);
                for (Token  v : valueList)  System.out.println("value  : " + v);
                System.out.println("column count (" + columnList.size()
                        + ") and value count (" + valueList.size()
                        + ") are not equal");
                return true;
            }

            insertingIntoTableDrive(columnList, valueList, tableName);
            return true;

        } catch (IllegalArgumentException ex) {
            System.out.println("insert syntax error: " + ex.getMessage());
            return true;
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Driver                                                             */
    /* ------------------------------------------------------------------ */
    private static void insertingIntoTableDrive(List<String> columnList,
                                                List<Token>  valueList,
                                                String       tableName) {

        TableContext ctx;
        try {
            ctx = TableContext.load(tableName);
        } catch (IOException e) {
            System.out.println("insert error: could not read table '" + tableName + "' : " + e);
            return;
        }
        if (ctx == null) return;

        /* -------- map the columns supplied by the user ----------------- */
        Map<String, Token> provided = new LinkedHashMap<>();
        for (int i = 0; i < columnList.size(); i++) {
            TableColumnInfo col = ctx.findColumn(columnList.get(i));
            if (col == null) {
                System.out.println("insert error: table '" + tableName
                        + "' has no column named '" + columnList.get(i) + "'");
                return;
            }
            String key = lower(col.name);
            if (provided.containsKey(key)) {
                System.out.println("insert error: column '" + col.name + "' was given more than once");
                return;
            }
            provided.put(key, valueList.get(i));
        }

        /* -------- resolve every column --------------------------------- */
        Map<String, Object> row     = new LinkedHashMap<>();
        Map<String, String> rowText = new LinkedHashMap<>();
        Set<String> autoAssigned    = new HashSet<>();

        long nextAuto = ctx.lastAutoIncrement;

        for (TableColumnInfo col : ctx.columns) {
            String key = lower(col.name);
            Token  tok = provided.get(key);
            Object value;

            if (tok == null) {
                if (col.autoIncrement) {
                    nextAuto++;
                    value = nextAuto;
                    autoAssigned.add(key);
                } else if (col.notNull) {
                    System.out.println("insert error: column '" + col.name
                            + "' is NOT NULL but no value was supplied");
                    return;
                } else {
                    value = null;
                }
            } else {
                try {
                    value = convertAndValidate(tok, col);
                } catch (IllegalArgumentException ex) {
                    System.out.println("insert error: " + ex.getMessage());
                    return;
                }
                if (col.autoIncrement && value instanceof Long) {
                    if ((Long) value > nextAuto) nextAuto = (Long) value;
                }
            }

            row.put(key, value);
            rowText.put(key, normalizeForHash(value));
        }

        ctx.lastAutoIncrement = nextAuto;

        /* -------- CHECK constraints ------------------------------------ */
        for (TableColumnInfo col : ctx.columns) {
            if (col.checkExpression == null) continue;
            boolean ok;
            try {
                ok = CheckEvaluator.evaluate(col.checkExpression, row);
            } catch (IllegalArgumentException ex) {
                System.out.println("insert error: invalid CHECK on column '" + col.name
                        + "' : " + ex.getMessage());
                return;
            }
            if (!ok) {
                System.out.println("insert error: CHECK constraint failed on column '"
                        + col.name + "' : check(" + col.checkExpression + ")");
                return;
            }
        }

        /* -------- write + index ---------------------------------------- */
        long rowOffset;
        try {
            Files.createDirectories(ctx.indexesDir);
            Files.createDirectories(ctx.uniquesDir);

            Map<String, HashMap<Long, List<Long>>> uniqueMaps = new LinkedHashMap<>();

            long rowIndex;
            try (RandomAccessFile raf = new RandomAccessFile(ctx.dataFile.toFile(), "rw")) {

                /* -------- UNIQUE validation -------------------------- */
                for (TableColumnInfo col : ctx.columns) {
                    if (!col.unique) continue;
                    String key  = lower(col.name);
                    String norm = rowText.get(key);
                    if (norm == null) continue;

                    HashMap<Long, List<Long>> map = loadHashFile(ctx.uniqueFile(col));
                    long h = hashOf(norm);
                    List<Long> bucket = map.get(h);
                    if (bucket != null) {
                        for (Long off : bucket) {
                            String existing = readValueAtOffset(raf, off, col);
                            if (norm.equals(existing)) {
                                System.out.println("insert error: UNIQUE constraint failed on column '"
                                        + col.name + "' : value already exists");
                                return;
                            }
                        }
                    }
                    uniqueMaps.put(key, map);
                }

                /* -------- PRIMARY KEY duplicate check ---------------- */
                HashMap<Long, List<Long>> pkMap = null;
                if (ctx.pkColumn != null) {
                    String pkKey = lower(ctx.pkColumn.name);
                    String norm  = rowText.get(pkKey);
                    if (norm != null) {
                        pkMap = loadHashFile(ctx.pkHashFile);
                        long h = hashOf(norm);
                        List<Long> bucket = pkMap.get(h);
                        boolean userSupplied = provided.containsKey(pkKey)
                                && !autoAssigned.contains(pkKey);
                        if (userSupplied && bucket != null) {
                            for (Long off : bucket) {
                                String existing = readValueAtOffset(raf, off, ctx.pkColumn);
                                if (norm.equals(existing)) {
                                    System.out.println("insert error: PRIMARY KEY value '"
                                            + norm + "' already exists");
                                    return;
                                }
                            }
                        }
                    }
                }

                /* -------- append the row ----------------------------- */
                rowIndex  = ctx.rowCount;
                rowOffset = rowIndex * ctx.rowBytes;
                raf.seek(rowOffset);
                for (TableColumnInfo col : ctx.columns) {
                    writeField(raf, col, row.get(lower(col.name)));
                }

                /* -------- page map ----------------------------------- */
                if (ctx.pkColumn != null) {
                    updatePageMap(raf, ctx, rowIndex,
                            rowText.get(lower(ctx.pkColumn.name)));
                }

                /* -------- primary key hash --------------------------- */
                if (ctx.pkColumn != null && pkMap != null) {
                    String norm = rowText.get(lower(ctx.pkColumn.name));
                    if (norm != null) {
                        long h = hashOf(norm);
                        List<Long> bucket = pkMap.get(h);
                        if (bucket == null) { bucket = new ArrayList<>(); pkMap.put(h, bucket); }
                        bucket.add(rowOffset);
                        saveHashFile(ctx.pkHashFile, pkMap);
                    }
                }
            }

            /* -------- unique hash files ------------------------------ */
            for (Map.Entry<String, HashMap<Long, List<Long>>> e : uniqueMaps.entrySet()) {
                String norm = rowText.get(e.getKey());
                if (norm == null) continue;
                long h = hashOf(norm);
                List<Long> bucket = e.getValue().get(h);
                if (bucket == null) { bucket = new ArrayList<>(); e.getValue().put(h, bucket); }
                bucket.add(rowOffset);

                TableColumnInfo col = ctx.findColumn(e.getKey());
                saveHashFile(ctx.uniqueFile(col), e.getValue());
            }

            /* -------- persist index bookkeeping ---------------------- */
            ctx.rowCount = rowIndex + 1;
            savePkIndex(ctx);

        } catch (IOException e) {
            System.out.println("something went wrong during Insertion of Data : " + e);
            return;
        }

        System.out.println("1 row inserted into table " + tableName);
    }

    /* ------------------------------------------------------------------ */
    /*  Value validation / conversion                                      */
    /* ------------------------------------------------------------------ */
    private static Object convertAndValidate(Token tok, TableColumnInfo col) {

        if (!tok.quoted && tok.raw.equalsIgnoreCase("null")) {
            if (col.notNull)
                throw new IllegalArgumentException("column '" + col.name
                        + "' is NOT NULL but NULL was supplied");
            return null;
        }

        String type = col.variableType;
        String low  = type.toLowerCase(Locale.ROOT);

        if (low.equals("numeric")) {
            if (tok.quoted)
                throw new IllegalArgumentException("numeric column '" + col.name
                        + "' cannot take the quoted value " + tok.raw);
            if (!tok.raw.matches("-?\\d+"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects a NUMERIC value but got " + tok.raw);
            try { return Long.parseLong(tok.raw); }
            catch (NumberFormatException e) {
                throw new IllegalArgumentException("NUMERIC value out of range for column '"
                        + col.name + "' : " + tok.raw);
            }
        }

        if (low.equals("decimal")) {
            if (tok.quoted)
                throw new IllegalArgumentException("decimal column '" + col.name
                        + "' cannot take the quoted value " + tok.raw);
            if (!tok.raw.matches("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects a DECIMAL value but got " + tok.raw);
            try { return Double.parseDouble(tok.raw); }
            catch (NumberFormatException e) {
                throw new IllegalArgumentException("DECIMAL value out of range for column '"
                        + col.name + "' : " + tok.raw);
            }
        }

        if (low.startsWith("string")) {
            String s   = tok.quoted ? unescapeQuoted(tok.raw) : tok.raw;
            int    len = s.getBytes(StandardCharsets.UTF_8).length;
            if (len > col.byteSize)
                throw new IllegalArgumentException("value is too long for column '"
                        + col.name + "' (max " + col.byteSize
                        + " bytes, got " + len + ")");
            return s;
        }

        String s = tok.quoted ? unescapeQuoted(tok.raw) : tok.raw;

        if (low.equals("date")) {
            if (!s.matches("\\d{4}-\\d{2}-\\d{2}"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects a DATE of the form yyyy-MM-dd but got " + s);
            try { LocalDate.parse(s, DATE_FORMAT); }
            catch (DateTimeParseException e) {
                throw new IllegalArgumentException("invalid DATE for column '"
                        + col.name + "' : " + s);
            }
            return s;
        }

        if (low.equals("time")) {
            if (!s.matches("\\d{2}[-:]\\d{2}[-:]\\d{2}"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects a TIME of the form hh-mm-ss but got " + s);
            try { LocalTime.parse(s.replace('-', ':'), TIME_FORMAT); }
            catch (DateTimeParseException e) {
                throw new IllegalArgumentException("invalid TIME for column '"
                        + col.name + "' : " + s);
            }
            return s;
        }

        if (low.equals("datetime")) {
            if (!s.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}[-:]\\d{2}[-:]\\d{2}"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects a DATETIME of the form yyyy-MM-dd hh-mm-ss but got " + s);
            try {
                LocalDate.parse(s.substring(0, 10), DATE_FORMAT);
                LocalTime.parse(s.substring(11).replace('-', ':'), TIME_FORMAT);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("invalid DATETIME for column '"
                        + col.name + "' : " + s);
            }
            return s;
        }

        throw new IllegalArgumentException("column '" + col.name
                + "' has an unknown variable type : " + type);
    }

    /* ------------------------------------------------------------------ */
    /*  Binary row storage                                                 */
    /* ------------------------------------------------------------------ */
    private static void writeField(RandomAccessFile raf, TableColumnInfo col, Object val)
            throws IOException {
        String low = col.variableType.toLowerCase(Locale.ROOT);

        if (low.equals("numeric")) {
            raf.writeLong(val == null ? NULL_LONG : (Long) val);
            return;
        }
        if (low.equals("decimal")) {
            raf.writeDouble(val == null ? NULL_DOUBLE : (Double) val);
            return;
        }

        byte[] buf = new byte[col.byteSize];
        if (val != null) {
            byte[] s = val.toString().getBytes(StandardCharsets.UTF_8);
            System.arraycopy(s, 0, buf, 0, Math.min(s.length, buf.length));
        }
        raf.write(buf);
    }

    private static String readValueAtOffset(RandomAccessFile raf, long byteOffset,
                                            TableColumnInfo col) throws IOException {
        raf.seek(byteOffset + col.fieldOffset);
        String low = col.variableType.toLowerCase(Locale.ROOT);

        if (low.equals("numeric")) {
            long v = raf.readLong();
            return v == NULL_LONG ? null : Long.toString(v);
        }
        if (low.equals("decimal")) {
            double d = raf.readDouble();
            return Double.isNaN(d) ? null : canonicalDouble(d);
        }

        byte[] buf = new byte[col.byteSize];
        raf.readFully(buf);
        int len = 0;
        while (len < buf.length && buf[len] != 0) len++;
        if (len == 0) return null;
        return new String(buf, 0, len, StandardCharsets.UTF_8);
    }

    /* ------------------------------------------------------------------ */
    /*  Index persistence                                                  */
    /* ------------------------------------------------------------------ */
    private static void savePkIndex(TableContext ctx) throws IOException {
        String content = "currentIndex:" + ctx.lastAutoIncrement + ";\n"
                       + "lastAutoIncrement:" + ctx.lastAutoIncrement + ";\n"
                       + "rowCount:" + ctx.rowCount + ";\n"
                       + "each_row_bytes:" + ctx.rowBytes + ";\n";
        Files.write(ctx.pkIndexFile, content.getBytes(StandardCharsets.UTF_8));
    }

    private static void updatePageMap(RandomAccessFile raf, TableContext ctx,
                                      long rowIndex, String lastKey) throws IOException {
        long pageIndex      = rowIndex / ROWS_PER_PAGE;
        long firstRowInPage = pageIndex * ROWS_PER_PAGE;
        long rowsInPage     = rowIndex - firstRowInPage + 1;

        PageMapEntry entry = new PageMapEntry();
        entry.startByte = firstRowInPage * ctx.rowBytes;
        entry.endByte   = entry.startByte + rowsInPage * ctx.rowBytes - 1;
        entry.rows      = rowsInPage;
        entry.firstKey  = nz(readValueAtOffset(raf, firstRowInPage * ctx.rowBytes, ctx.pkColumn));
        entry.lastKey   = nz(lastKey);

        Map<Long, PageMapEntry> pages = loadPageMap(ctx.pageMapFile);
        pages.put(pageIndex, entry);
        savePageMap(ctx.pageMapFile, pages);
    }

    private static Map<Long, PageMapEntry> loadPageMap(Path file) throws IOException {
        Map<Long, PageMapEntry> pages = new LinkedHashMap<>();
        if (!Files.exists(file)) return pages;
        for (String line : Files.readAllLines(file)) {
            line = line.trim();
            if (line.isEmpty()) continue;
            PageMapEntry e = new PageMapEntry();
            long pageIndex = -1;
            for (String part : line.split(";")) {
                int idx = part.indexOf("::");
                if (idx < 0) continue;
                String k = part.substring(0, idx).trim();
                String v = part.substring(idx + 2).trim();
                switch (k) {
                    case "page":      try { pageIndex    = Long.parseLong(v); } catch (NumberFormatException ignore) {} break;
                    case "startByte": try { e.startByte  = Long.parseLong(v); } catch (NumberFormatException ignore) {} break;
                    case "endByte":   try { e.endByte    = Long.parseLong(v); } catch (NumberFormatException ignore) {} break;
                    case "rows":      try { e.rows       = Long.parseLong(v); } catch (NumberFormatException ignore) {} break;
                    case "firstKey":  e.firstKey = v; break;
                    case "lastKey":   e.lastKey  = v; break;
                    default: break;
                }
            }
            if (pageIndex >= 0) pages.put(pageIndex, e);
        }
        return pages;
    }

    private static void savePageMap(Path file, Map<Long, PageMapEntry> pages) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Long, PageMapEntry> e : pages.entrySet()) {
            PageMapEntry p = e.getValue();
            sb.append("page::").append(e.getKey())
              .append(";startByte::").append(p.startByte)
              .append(";endByte::").append(p.endByte)
              .append(";firstKey::").append(nz(p.firstKey))
              .append(";lastKey::").append(nz(p.lastKey))
              .append(";rows::").append(p.rows)
              .append(";\n");
        }
        Files.write(file, sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private static HashMap<Long, List<Long>> loadHashFile(Path file) {
        if (file == null || !Files.exists(file)) return new HashMap<>();
        try {
            if (Files.size(file) == 0) return new HashMap<>();
            try (ObjectInputStream in =
                         new ObjectInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
                Object o = in.readObject();
                if (o instanceof HashMap) return (HashMap<Long, List<Long>>) o;
            }
        } catch (IOException | ClassNotFoundException e) {
            System.out.println("warning: could not read hash index '" + file + "' : " + e.getMessage());
        }
        return new HashMap<>();
    }

    private static void saveHashFile(Path file, HashMap<Long, List<Long>> map) throws IOException {
        Files.createDirectories(file.getParent());
        try (ObjectOutputStream out =
                     new ObjectOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
            out.writeObject(map);
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Helpers                                                            */
    /* ------------------------------------------------------------------ */
    private static String lower(String s) { return s.toLowerCase(Locale.ROOT); }

    private static String nz(String s) { return s == null ? "" : s; }

    private static long hashOf(String s) {
        long h = 1125899906842597L;
        for (int i = 0; i < s.length(); i++) h = 31L * h + s.charAt(i);
        return h;
    }

    private static String normalizeForHash(Object val) {
        if (val == null) return null;
        if (val instanceof Double) {
            double d = (Double) val;
            if (Double.isNaN(d)) return null;
            return canonicalDouble(d);
        }
        return val.toString();
    }

    private static String canonicalDouble(double d) {
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    private static int byteSizeOf(String type) {
        if (type == null) return 0;
        String t = type.trim();
        Matcher m = STRING_TYPE.matcher(t);
        if (m.matches()) {
            try { return Integer.parseInt(m.group(1)); }
            catch (NumberFormatException e) { return 0; }
        }
        switch (t.toLowerCase(Locale.ROOT)) {
            case "numeric":  return 8;
            case "decimal":  return 8;
            case "date":     return 10;
            case "time":     return 8;
            case "datetime": return 19;
            case "string":   return 255;
            default:         return 0;
        }
    }

    private static String unescapeQuoted(String raw) {
        if (raw.length() < 2) return raw;
        char q = raw.charAt(0);
        if ((q != '\'' && q != '"') || raw.charAt(raw.length() - 1) != q) return raw;

        String body = raw.substring(1, raw.length() - 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '\\' && i + 1 < body.length()) {
                char n = body.charAt(i + 1);
                switch (n) {
                    case 'n':  sb.append('\n'); i++; continue;
                    case 't':  sb.append('\t'); i++; continue;
                    case 'r':  sb.append('\r'); i++; continue;
                    case '0':  sb.append('\0'); i++; continue;
                    case '"':  sb.append('"');  i++; continue;
                    case '\'': sb.append('\''); i++; continue;
                    case '\\': sb.append('\\'); i++; continue;
                    default:   sb.append(n);    i++; continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static List<String> splitTopLevel(String s, char delimiter) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        boolean inSingle = false, inDouble = false;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingle) { if (c == '\'') inSingle = false; continue; }
            if (inDouble) { if (c == '"')  inDouble = false; continue; }
            if (c == '\'') { inSingle = true; continue; }
            if (c == '"')  { inDouble = true; continue; }
            if (c == '(' || c == '[') depth++;
            else if (c == ')' || c == ']') depth--;
            else if (c == delimiter && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }

    /* ------------------------------------------------------------------ */
    /*  CHECK expression evaluator                                         */
    /* ------------------------------------------------------------------ */
    private static final class CheckEvaluator {

        private static final String IDENT   = "ident";
        private static final String NUMBER  = "number";
        private static final String STRING  = "string";
        private static final String KW      = "kw";
        private static final String OP      = "op";
        private static final String LPAREN  = "(";
        private static final String RPAREN  = ")";
        private static final String COMMA   = ",";

        private static final class Tok {
            final String kind, text;
            Tok(String kind, String text) { this.kind = kind; this.text = text; }
        }

        private final String expression;
        private final Map<String, Object> row;
        private final List<Tok> toks = new ArrayList<>();
        private int p = 0;

        private CheckEvaluator(String expression, Map<String, Object> row) {
            this.expression = expression;
            this.row = row;
        }

        static boolean evaluate(String expression, Map<String, Object> row) {
            CheckEvaluator ev = new CheckEvaluator(expression, row);
            ev.tokenize();
            if (ev.toks.isEmpty()) throw new IllegalArgumentException("empty CHECK expression");
            boolean v = ev.parseOr();
            if (ev.p < ev.toks.size())
                throw new IllegalArgumentException("unexpected token '" + ev.toks.get(ev.p).text + "'");
            return v;
        }

        private void tokenize() {
            int i = 0;
            String s = expression;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (Character.isWhitespace(c)) { i++; continue; }
                if (c == '(') { toks.add(new Tok(LPAREN, "(")); i++; continue; }
                if (c == ')') { toks.add(new Tok(RPAREN, ")")); i++; continue; }
                if (c == ',') { toks.add(new Tok(COMMA,  ",")); i++; continue; }

                if (c == '\'' || c == '"') {
                    char q = c; i++;
                    StringBuilder sb = new StringBuilder();
                    while (i < s.length()) {
                        char ch = s.charAt(i);
                        if (ch == '\\' && i + 1 < s.length()) { sb.append(s.charAt(i + 1)); i += 2; continue; }
                        if (ch == q) { i++; break; }
                        sb.append(ch); i++;
                    }
                    toks.add(new Tok(STRING, sb.toString()));
                    continue;
                }

                if (Character.isDigit(c)
                        || (c == '-' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1)))) {
                    int start = i; i++;
                    while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
                    toks.add(new Tok(NUMBER, s.substring(start, i)));
                    continue;
                }

                if (Character.isLetter(c) || c == '_') {
                    int start = i;
                    while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) i++;
                    String word = s.substring(start, i);
                    String low  = word.toLowerCase(Locale.ROOT);
                    if (low.equals("and") || low.equals("or") || low.equals("not") || low.equals("is")
                            || low.equals("in") || low.equals("null") || low.equals("true")
                            || low.equals("false") || low.equals("like")) {
                        toks.add(new Tok(KW, low));
                    } else {
                        toks.add(new Tok(IDENT, word));
                    }
                    continue;
                }

                if (i + 1 < s.length()) {
                    String two = s.substring(i, i + 2);
                    if (two.equals(">=") || two.equals("<=") || two.equals("!=")
                            || two.equals("<>") || two.equals("==")) {
                        toks.add(new Tok(OP, two)); i += 2; continue;
                    }
                }
                if (c == '=' || c == '>' || c == '<') {
                    toks.add(new Tok(OP, String.valueOf(c))); i++; continue;
                }
                throw new IllegalArgumentException("unexpected character '" + c + "' in CHECK expression");
            }
        }

        private boolean match(String kind) {
            if (p < toks.size() && toks.get(p).kind.equals(kind)) { p++; return true; }
            return false;
        }

        private void expect(String kind) {
            if (!match(kind))
                throw new IllegalArgumentException("expected '" + kind + "' in CHECK expression");
        }

        private boolean matchKw(String word) {
            if (p < toks.size() && KW.equals(toks.get(p).kind)
                    && toks.get(p).text.equalsIgnoreCase(word)) { p++; return true; }
            return false;
        }

        private boolean peekKw(String word) { return peekKwAt(0, word); }

        private boolean peekKwAt(int off, String word) {
            int idx = p + off;
            return idx < toks.size() && KW.equals(toks.get(idx).kind)
                    && toks.get(idx).text.equalsIgnoreCase(word);
        }

        private void expectKw(String word) {
            if (!matchKw(word))
                throw new IllegalArgumentException("expected '" + word + "' in CHECK expression");
        }

        private boolean parseOr() {
            boolean v = parseAnd();
            while (matchKw("or")) { boolean r = parseAnd(); v = v || r; }
            return v;
        }

        private boolean parseAnd() {
            boolean v = parseNot();
            while (matchKw("and")) { boolean r = parseNot(); v = v && r; }
            return v;
        }

        private boolean parseNot() {
            if (matchKw("not")) return !parseNot();
            return parsePrimary();
        }

        private boolean parsePrimary() {
            if (match(LPAREN)) {
                boolean v = parseOr();
                expect(RPAREN);
                return v;
            }

            Object left = parseOperand();

            if (matchKw("is")) {
                boolean neg = matchKw("not");
                expectKw("null");
                boolean isNull = left == null;
                return neg ? !isNull : isNull;
            }

            if (peekKw("not") && peekKwAt(1, "in")) {
                p++;
                expectKw("in");
                expect(LPAREN);
                List<Object> vals = new ArrayList<>();
                vals.add(parseOperand());
                while (match(COMMA)) vals.add(parseOperand());
                expect(RPAREN);
                for (Object v : vals) if (valuesEqual(left, v)) return false;
                return true;
            }

            if (matchKw("in")) {
                expect(LPAREN);
                List<Object> vals = new ArrayList<>();
                vals.add(parseOperand());
                while (match(COMMA)) vals.add(parseOperand());
                expect(RPAREN);
                for (Object v : vals) if (valuesEqual(left, v)) return true;
                return false;
            }

            if (peekKw("like") || (peekKw("not") && peekKwAt(1, "like")))
                throw new IllegalArgumentException("LIKE is not supported in CHECK expressions");

            if (p >= toks.size() || !OP.equals(toks.get(p).kind))
                throw new IllegalArgumentException("expected a comparison operator");

            String op = toks.get(p++).text;
            Object right = parseOperand();
            return compare(left, right, op);
        }

        private Object parseOperand() {
            if (p >= toks.size())
                throw new IllegalArgumentException("unexpected end of CHECK expression");

            Tok t = toks.get(p);
            if (LPAREN.equals(t.kind)) {
                p++;
                Object v = parseOperand();
                expect(RPAREN);
                return v;
            }
            p++;

            switch (t.kind) {
                case NUMBER: return new BigDecimal(t.text);
                case STRING: return t.text;
                case IDENT:  return row.get(t.text.toLowerCase(Locale.ROOT));
                case KW:
                    if (t.text.equalsIgnoreCase("null"))  return null;
                    if (t.text.equalsIgnoreCase("true"))  return Boolean.TRUE;
                    if (t.text.equalsIgnoreCase("false")) return Boolean.FALSE;
                    throw new IllegalArgumentException("unexpected keyword '" + t.text + "'");
                default:
                    throw new IllegalArgumentException("unexpected token '" + t.text + "'");
            }
        }

        private boolean compare(Object a, Object b, String op) {
            if (a == null || b == null) return false;
            int cmp;
            if (a instanceof Number && b instanceof Number) {
                cmp = toBigDecimal(a).compareTo(toBigDecimal(b));
            } else if (a instanceof Boolean && b instanceof Boolean) {
                cmp = Boolean.compare((Boolean) a, (Boolean) b);
            } else {
                cmp = a.toString().compareTo(b.toString());
            }
            switch (op) {
                case "=":  case "==": return cmp == 0;
                case "!=": case "<>": return cmp != 0;
                case ">":             return cmp >  0;
                case ">=":            return cmp >= 0;
                case "<":             return cmp <  0;
                case "<=":            return cmp <= 0;
                default: throw new IllegalArgumentException("unknown operator '" + op + "'");
            }
        }

        private boolean valuesEqual(Object a, Object b) {
            if (a == null && b == null) return true;
            if (a == null || b == null) return false;
            if (a instanceof Number && b instanceof Number)
                return toBigDecimal(a).compareTo(toBigDecimal(b)) == 0;
            return a.toString().equals(b.toString());
        }

        private BigDecimal toBigDecimal(Object n) {
            if (n instanceof BigDecimal) return (BigDecimal) n;
            if (n instanceof Double || n instanceof Float)
                return BigDecimal.valueOf(((Number) n).doubleValue());
            return BigDecimal.valueOf(((Number) n).longValue());
        }
    }
}