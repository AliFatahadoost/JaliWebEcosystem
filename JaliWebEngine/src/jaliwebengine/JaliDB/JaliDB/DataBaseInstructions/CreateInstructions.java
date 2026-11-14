package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CreateInstructions {

    private static final int NUMERIC_BYTES  = 8;   // BigInt
    private static final int DECIMAL_BYTES  = 8;   // double
    private static final int DATE_BYTES     = 10;  // String(10)
    private static final int TIME_BYTES     = 8;   // String(8)
    private static final int DATETIME_BYTES = 19;  // String(19)
    private static final int DEFAULT_STRING_BYTES = 255;

    private static int columnByteSize(String variableType) {
        if (variableType == null) return 0;
        String t = variableType.trim();

        Matcher m = Pattern.compile("^string\\s*\\((\\d+)\\)$", Pattern.CASE_INSENSITIVE).matcher(t);
        if (m.matches()) return Integer.parseInt(m.group(1));

        switch (t.toLowerCase(Locale.ROOT)) {
            case "numeric":  return NUMERIC_BYTES;
            case "decimal":  return DECIMAL_BYTES;
            case "date":     return DATE_BYTES;
            case "time":     return TIME_BYTES;
            case "datetime": return DATETIME_BYTES;
            case "string":   return DEFAULT_STRING_BYTES;
            default:         return 0;
        }
    }

    private static int calculateRowBytes(ArrayList<tableColumn> tableColumns) {
        int total = 0;
        for (tableColumn col : tableColumns) total += columnByteSize(col.variableType);
        return total;
    }

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private static final Set<String> CHECK_KEYWORDS = new HashSet<>(Arrays.asList(
            "and", "or", "not", "null", "is", "in", "like", "between",
            "true", "false", "exists", "case", "when", "then", "else", "end"
    ));

    private static class tableColumn {
        public String name;
        public String variableType;
        public ArrayList<String> properties;

        public tableColumn() { properties = new ArrayList<>(); }
    }

    public static boolean CreateInstructionFamily(String commandInp) {
        if (commandInp == null) return false;

        String lower = commandInp.toLowerCase(Locale.ROOT);
        int ci = lower.indexOf("create");
        if (ci == -1) return false;

        String rest = commandInp.substring(ci + "create".length()).trim();
        if (!rest.toLowerCase(Locale.ROOT).startsWith("table")) {
            System.out.println("only CREATE TABLE is supported by this instruction family");
            return true;
        }
        rest = rest.substring("table".length()).trim();

        String tableName;
        int sp = firstWhitespace(rest);
        if (sp == -1) { tableName = rest; rest = ""; }
        else { tableName = rest.substring(0, sp).trim(); rest = rest.substring(sp + 1).trim(); }

        if (tableName.isEmpty() || !IDENTIFIER.matcher(tableName).matches()) {
            System.out.println("invalid table name : " + tableName);
            return true;
        }
        if (rest.isEmpty()) {
            System.out.println("no columns were given for table : " + tableName);
            return true;
        }

        ArrayList<tableColumn> tableColumns = new ArrayList<>();
        Set<String> usedNames = new HashSet<>();

        tableColumn systemIdColumn = new tableColumn();
        systemIdColumn.name = tableName + "_system_id";
        systemIdColumn.variableType = VariableTypes.numeric.name();
        systemIdColumn.properties.add(PropertiesTypes.autoIncrement.getName());
        tableColumns.add(systemIdColumn);
        usedNames.add(systemIdColumn.name.toLowerCase(Locale.ROOT));

        tableColumn systemLockedByColumn = new tableColumn();
        systemLockedByColumn.name = tableName + "_system_lockedBy";
        systemLockedByColumn.variableType = VariableTypes.numeric.name();
        tableColumns.add(systemLockedByColumn);
        usedNames.add(systemLockedByColumn.name.toLowerCase(Locale.ROOT));

        List<String> columnDefs = splitTopLevel(rest, ',');
        for (String rawDef : columnDefs) {
            String def = rawDef.trim();
            if (def.isEmpty()) continue;

            tableColumn col = parseColumnDefinition(def);
            if (col == null) return true;

            if (!usedNames.add(col.name.toLowerCase(Locale.ROOT))) {
                System.out.println("duplicate column name : " + col.name);
                return true;
            }
            tableColumns.add(col);
        }

        if (!validateChecks(tableColumns, usedNames)) return true;

        Path tablesRoute        = Paths.get("tablesFolder/" + tableName);
        Path propertiesFileRoute = tablesRoute.resolve(tableName + "_properties.txt");
        Path dataFileRoute       = tablesRoute.resolve(tableName + "_data.txt");
        Path indexesRoute        = tablesRoute.resolve("indexes");
        Path uniquesRoute        = tablesRoute.resolve("uniques");
        Path indexFileRoute      = indexesRoute.resolve(tableName + "_primaryKeyIndex.txt");
        Path pkHashFileRoute     = indexesRoute.resolve(tableName + "_primaryKey.hash");
        Path pageMapFileRoute    = indexesRoute.resolve(tableName + "_pageMap.txt");

        if (Files.exists(tablesRoute) || Files.exists(propertiesFileRoute)
                || Files.exists(dataFileRoute) || Files.exists(indexFileRoute)) {
            System.out.println("table already Exists please first get rid of the old one if you are trying to recreate it");
            return true;
        }

        try {
            Files.createDirectories(tablesRoute);
            Files.createDirectories(indexesRoute);
            Files.createDirectories(uniquesRoute);

            Files.write(propertiesFileRoute, new byte[0]);
            Files.write(dataFileRoute,       new byte[0]);
            Files.write(indexFileRoute,
                    ("currentIndex:0;\n"
                   + "lastAutoIncrement:0;\n"
                   + "rowCount:0;\n"
                   + "each_row_bytes:" + calculateRowBytes(tableColumns) + ";\n")
                            .getBytes());
            Files.write(pkHashFileRoute, emptyHashFileBytes());
            Files.write(pageMapFileRoute, new byte[0]);

            for (tableColumn col : tableColumns) {
                if (col.properties.contains(PropertiesTypes.unique.getName())) {
                    Path uniqueFile = uniquesRoute.resolve(col.name + "_unique.hash");
                    Files.write(uniqueFile, emptyHashFileBytes());
                }
            }

            StringBuilder content = new StringBuilder();
            for (int i = 0; i < tableColumns.size(); i++) {
                tableColumn col = tableColumns.get(i);
                content.append("column::").append(i)
                       .append(";name::").append(col.name)
                       .append(";variableType::").append(col.variableType)
                       .append(";properties::[");
                for (int p = 0; p < col.properties.size(); p++) {
                    if (p > 0) content.append(',');
                    content.append(col.properties.get(p));
                }
                content.append("];\n");
            }
            Files.write(propertiesFileRoute, content.toString().getBytes());
        } catch (IOException e) {
            System.out.println("something went wrong during the HardDrive Save within CreateInstuctionFamily for creating a table\n"
                    + e.toString());
            try {
                deleteRecursively(tablesRoute);
            } catch (IOException ex) {
                System.out.println("something went wrong during the HardDrive Failiur recovery trying to delete corrupted files within CreateInstuctionFamily for creating a table\n"
                        + ex.toString());
            }
            return true;
        }

        System.out.println("table successfully created");
        return true;
    }

    /* ------------------------------------------------------------------ */
    /*  Helpers                                                            */
    /* ------------------------------------------------------------------ */
    private static byte[] emptyHashFileBytes() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bos)) {
            out.writeObject(new HashMap<Long, List<Long>>());
        }
        return bos.toByteArray();
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (path == null || !Files.exists(path)) return;
        if (Files.isDirectory(path)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(path)) {
                for (Path child : ds) deleteRecursively(child);
            }
        }
        Files.deleteIfExists(path);
    }

    private static tableColumn parseColumnDefinition(String def) {
        tableColumn col = new tableColumn();

        int i = 0;
        while (i < def.length() && !Character.isWhitespace(def.charAt(i))) i++;
        col.name = def.substring(0, i);

        if (col.name.isEmpty()) {
            System.out.println("a column was passed without a name : " + def);
            return null;
        }
        if (!IDENTIFIER.matcher(col.name).matches()) {
            System.out.println("invalid column name : " + col.name);
            return null;
        }

        i = skipWhitespace(def, i);
        if (i >= def.length()) {
            System.out.println("a column was passed without variable type : " + def);
            return null;
        }

        int typeStart = i;
        while (i < def.length() && !Character.isWhitespace(def.charAt(i)) && def.charAt(i) != '(') i++;
        String typeName = def.substring(typeStart, i);

        int afterType = skipWhitespace(def, i);
        String typeArgument = null;
        if (afterType < def.length() && def.charAt(afterType) == '(') {
            int close = matchingParen(def, afterType);
            if (close == -1) {
                System.out.println("unbalanced parentheses in the variable type of column : " + col.name);
                return null;
            }
            typeArgument = def.substring(afterType + 1, close).trim();
            i = close + 1;
        } else {
            i = afterType;
        }

        VariableTypes matchedType = null;
        for (VariableTypes t : VariableTypes.values()) {
            if (t.isItMyType(typeName)) { matchedType = t; break; }
        }
        if (matchedType == null) {
            System.out.println("invalid Type : " + typeName);
            return null;
        }

        if (typeArgument != null) {
            if (matchedType != VariableTypes.string) {
                System.out.println("only STRING takes a length, column " + col.name
                        + " was given : " + typeName + "(" + typeArgument + ")");
                return null;
            }
            if (!typeArgument.matches("\\d+")) {
                System.out.println("STRING length must be a number, column " + col.name
                        + " was given : " + typeArgument);
                return null;
            }
            int length;
            try { length = Integer.parseInt(typeArgument); }
            catch (NumberFormatException ex) {
                System.out.println("STRING length is too big for column : " + col.name);
                return null;
            }
            if (length <= 0) {
                System.out.println("STRING length must be greater than zero, column : " + col.name);
                return null;
            }
            col.variableType = "String(" + length + ")";
        } else {
            col.variableType = matchedType.name();
        }

        String propertiesString = def.substring(i).trim();
        if (!propertiesString.isEmpty() && !parseProperties(propertiesString, col)) return null;

        return col;
    }

    private static boolean parseProperties(String propertiesString, tableColumn col) {
        int i = 0;
        while (i < propertiesString.length()) {
            i = skipWhitespace(propertiesString, i);
            if (i >= propertiesString.length()) break;

            if (wordAt(propertiesString, i, "not")) {
                int next = skipWhitespace(propertiesString, i + 3);
                if (wordAt(propertiesString, next, "null")) {
                    col.properties.add(PropertiesTypes.notNull.getName());
                    i = next + 4; continue;
                }
                System.out.println("expected NULL after NOT in column : " + col.name);
                return false;
            }

            if (wordAt(propertiesString, i, "auto")) {
                int next = skipWhitespace(propertiesString, i + 4);
                if (wordAt(propertiesString, next, "increment")) {
                    col.properties.add(PropertiesTypes.autoIncrement.getName());
                    i = next + 9; continue;
                }
                System.out.println("expected INCREMENT after AUTO in column : " + col.name);
                return false;
            }

            if (wordAt(propertiesString, i, "primary")) {
                int next = skipWhitespace(propertiesString, i + 7);
                if (wordAt(propertiesString, next, "key")) {
                    col.properties.add(PropertiesTypes.primaryKey.getName());
                    i = next + 3; continue;
                }
                System.out.println("expected KEY after PRIMARY in column : " + col.name);
                return false;
            }

            if (wordAt(propertiesString, i, "unique")) {
                col.properties.add(PropertiesTypes.unique.getName());
                i += 6; continue;
            }

            if (wordAt(propertiesString, i, "check")) {
                int next = skipWhitespace(propertiesString, i + 5);
                if (next >= propertiesString.length() || propertiesString.charAt(next) != '(') {
                    System.out.println("CHECK must be followed by a parenthesised expression in column : " + col.name);
                    return false;
                }
                int close = matchingParen(propertiesString, next);
                if (close == -1) {
                    System.out.println("unbalanced parentheses in CHECK of column : " + col.name);
                    return false;
                }
                if (propertiesString.substring(next + 1, close).trim().isEmpty()) {
                    System.out.println("CHECK of column " + col.name + " has an empty expression");
                    return false;
                }
                col.properties.add(propertiesString.substring(i, close + 1));
                i = close + 1; continue;
            }

            System.out.println("None of the properties given were Valid. near : " + propertiesString.substring(i));
            return false;
        }
        return true;
    }

    private static boolean validateChecks(ArrayList<tableColumn> tableColumns, Set<String> columnNames) {
        for (tableColumn col : tableColumns) {
            for (String property : col.properties) {
                String body = checkBody(property);
                if (body == null) continue;

                String withoutLiterals = body.replaceAll("'[^']*'", "''");
                Matcher m = IDENTIFIER.matcher(withoutLiterals);
                while (m.find()) {
                    String token = m.group();
                    String tokenLower = token.toLowerCase(Locale.ROOT);
                    if (CHECK_KEYWORDS.contains(tokenLower)) continue;
                    if (!columnNames.contains(tokenLower)) {
                        System.out.println("CHECK on column " + col.name
                                + " references an unknown column : " + token);
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static String checkBody(String property) {
        if (!property.toLowerCase(Locale.ROOT).startsWith("check")) return null;
        int i = skipWhitespace(property, 5);
        if (i >= property.length() || property.charAt(i) != '(') return null;
        int close = matchingParen(property, i);
        if (close == -1) return null;
        return property.substring(i + 1, close);
    }

    private static int firstWhitespace(String s) {
        for (int i = 0; i < s.length(); i++)
            if (Character.isWhitespace(s.charAt(i))) return i;
        return -1;
    }

    private static int skipWhitespace(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static boolean wordAt(String s, int index, String word) {
        if (index < 0 || index + word.length() > s.length()) return false;
        if (!s.regionMatches(true, index, word, 0, word.length())) return false;
        int end = index + word.length();
        if (end == s.length()) return true;
        char c = s.charAt(end);
        return !Character.isLetterOrDigit(c) && c != '_';
    }

    private static int matchingParen(String s, int openIndex) {
        int depth = 0;
        boolean inSingleQuote = false;
        for (int i = openIndex; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingleQuote) {
                if (c == '\'') inSingleQuote = false;
                continue;
            }
            if (c == '\'') { inSingleQuote = true; continue; }
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static ArrayList<String> splitTopLevel(String s, char delimiter) {
        ArrayList<String> parts = new ArrayList<>();
        int depth = 0;
        boolean inSingleQuote = false;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingleQuote) { if (c == '\'') inSingleQuote = false; continue; }
            if (c == '\'') { inSingleQuote = true; continue; }
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == delimiter && depth == 0) {
                parts.add(s.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(s.substring(start));
        return parts;
    }
}