package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UpdateInstruction {

    /* ------------------------------------------------------------------ */
    /*  Constants                                                          */
    /* ------------------------------------------------------------------ */
    private static final long NULL_LONG   = Long.MIN_VALUE;
    private static final Pattern STRING_TYPE = Pattern.compile(
            "^string\\s*\\(\\s*(\\d+)\\s*\\)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROPERTY_LINE = Pattern.compile(
            "^\\s*column::(\\d+)\\s*;\\s*name::([^;]+)\\s*;\\s*variableType::([^;]+)\\s*;\\s*properties::\\[(.*)\\]\\s*;?\\s*$");

    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "set", "where", "and", "or", "not", "is", "in", "like", "between",
            "null", "true", "false", "asc", "desc"));

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    /* ================================================================== */
    /*  Token / Reader                                                     */
    /* ================================================================== */
    private static final class Token {
        final String raw;
        final boolean quoted;
        Token(String raw, boolean quoted) { this.raw = raw; this.quoted = quoted; }
    }

    private static final class Reader {
        private final String s;
        private int pos = 0;
        Reader(String s) { this.s = s; }

        int position() { return pos; }
        void position(int p) { pos = p; }
        void advance() { if (pos < s.length()) pos++; }

        void skipSpaces() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }
        char peek() { return pos < s.length() ? s.charAt(pos) : '\0'; }
        boolean match(char c) { return pos < s.length() && s.charAt(pos) == c; }
        boolean hasMore() { skipSpaces(); return pos < s.length(); }

        void expect(char c) {
            skipSpaces();
            if (!match(c)) throw new IllegalArgumentException(
                    "expected '" + c + "' at position " + pos);
            pos++;
        }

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

        boolean peekKeyword(String kw) {
            int save = pos; boolean r = tryKeyword(kw); pos = save; return r;
        }

        String readIdentifier() {
            skipSpaces();
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isLetterOrDigit(c) || c == '_' || c == '$') pos++;
                else break;
            }
            return s.substring(start, pos);
        }

        Token readValueToken() {
            skipSpaces();
            char c = peek();
            if (c == '"' || c == '\'') {
                char q = c; int start = pos++;
                while (pos < s.length()) {
                    char ch = s.charAt(pos);
                    if (ch == '\\' && pos + 1 < s.length()) { pos += 2; continue; }
                    if (ch == q) { pos++; break; }
                    pos++;
                }
                return new Token(s.substring(start, pos), true);
            }
            int start = pos;
            while (pos < s.length()) {
                char ch = s.charAt(pos);
                if (Character.isWhitespace(ch) || ch == ',' || ch == ')' || ch == '('
                        || ch == '=' || ch == '<' || ch == '>') break;
                pos++;
            }
            return new Token(s.substring(start, pos), false);
        }

        String tryOp() {
            skipSpaces();
            if (pos >= s.length()) return null;
            char c = s.charAt(pos);
            if (c == '=') { pos++; return "="; }
            if (c == '<') {
                if (pos + 1 < s.length() && s.charAt(pos+1) == '=') { pos += 2; return "<="; }
                if (pos + 1 < s.length() && s.charAt(pos+1) == '>') { pos += 2; return "<>"; }
                pos++; return "<";
            }
            if (c == '>') {
                if (pos + 1 < s.length() && s.charAt(pos+1) == '=') { pos += 2; return ">="; }
                pos++; return ">";
            }
            if (c == '!' && pos + 1 < s.length() && s.charAt(pos+1) == '=') { pos += 2; return "<>"; }
            return null;
        }
    }

    /* ================================================================== */
    /*  Expression AST                                                     */
    /* ================================================================== */
    private interface Expr { Object eval(Map<String, Object> row); }

    private static final class LiteralExpr implements Expr {
        final Object value;
        LiteralExpr(Object v) { this.value = v; }
        @Override public Object eval(Map<String, Object> row) { return value; }
    }

    private static final class ColumnRefExpr implements Expr {
        final String alias, column;
        ColumnRefExpr(String a, String c) { this.alias = a; this.column = c; }
        @Override public Object eval(Map<String, Object> row) {
            String key = lower(column);
            if (row.containsKey(key)) return row.get(key);
            if (alias != null) {
                String ak = lower(alias) + "." + key;
                if (row.containsKey(ak)) return row.get(ak);
            }
            for (Map.Entry<String, Object> e : row.entrySet()) {
                if (e.getKey().endsWith("." + key)) return e.getValue();
            }
            throw new IllegalArgumentException("unknown column: " + column);
        }
    }

    private static final class ArithExpr implements Expr {
        final String op; final Expr left, right;
        ArithExpr(String op, Expr l, Expr r) { this.op = op; left = l; right = r; }
        @Override public Object eval(Map<String, Object> row) {
            Object l = left.eval(row), r = right.eval(row);
            if (l == null || r == null) return null;
            if (!(l instanceof Number) || !(r instanceof Number))
                throw new IllegalArgumentException("arithmetic on non-numeric value");
            boolean bothLong = (l instanceof Long) && (r instanceof Long) && !"/".equals(op);
            long ll = bothLong ? (Long) l : 0L;
            long rl = bothLong ? (Long) r : 0L;
            double dl = ((Number) l).doubleValue();
            double dr = ((Number) r).doubleValue();
            switch (op) {
                case "+": return bothLong ? (Object)(ll + rl) : (Object)(dl + dr);
                case "-": return bothLong ? (Object)(ll - rl) : (Object)(dl - dr);
                case "*": return bothLong ? (Object)(ll * rl) : (Object)(dl * dr);
                case "/":
                    if (dr == 0) throw new IllegalArgumentException("division by zero");
                    return dl / dr;
                default: throw new IllegalArgumentException("unknown arithmetic op: " + op);
            }
        }
    }

    private static final class BinaryExpr implements Expr {
        final String op; final Expr left, right;
        BinaryExpr(String op, Expr l, Expr r) { this.op = op; left = l; right = r; }
        @Override public Object eval(Map<String, Object> row) {
            if ("AND".equals(op)) {
                Boolean l = toBool(left.eval(row));
                if (Boolean.FALSE.equals(l)) return false;
                Boolean r = toBool(right.eval(row));
                if (Boolean.FALSE.equals(r)) return false;
                if (l == null || r == null) return null;
                return true;
            }
            if ("OR".equals(op)) {
                Boolean l = toBool(left.eval(row));
                if (Boolean.TRUE.equals(l)) return true;
                Boolean r = toBool(right.eval(row));
                if (Boolean.TRUE.equals(r)) return true;
                if (l == null || r == null) return null;
                return false;
            }
            return evalCompare(op, left.eval(row), right.eval(row));
        }
    }

    private static final class UnaryExpr implements Expr {
        final String op; final Expr e;
        UnaryExpr(String op, Expr e) { this.op = op; this.e = e; }
        @Override public Object eval(Map<String, Object> row) {
            Object v = e.eval(row);
            if ("NOT".equals(op)) { Boolean b = toBool(v); return b == null ? null : !b; }
            if ("-".equals(op)) {
                if (v == null) return null;
                if (v instanceof Long) return -(Long) v;
                if (v instanceof Number) return -((Number) v).doubleValue();
                throw new IllegalArgumentException("unary minus on non-numeric value");
            }
            return v;
        }
    }

    private static final class IsNullExpr implements Expr {
        final Expr e; final boolean negated;
        IsNullExpr(Expr e, boolean n) { this.e = e; negated = n; }
        @Override public Object eval(Map<String, Object> row) {
            boolean isNull = e.eval(row) == null;
            return negated ? !isNull : isNull;
        }
    }

    private static final class LikeExpr implements Expr {
        final Expr target, pattern; final boolean negated;
        LikeExpr(Expr t, Expr p, boolean n) { target = t; pattern = p; negated = n; }
        @Override public Object eval(Map<String, Object> row) {
            Object t = target.eval(row), p = pattern.eval(row);
            if (t == null || p == null) return null;
            boolean m = likeMatch(t.toString(), p.toString());
            return negated ? !m : m;
        }
    }

    private static final class InExpr implements Expr {
        final Expr target; final List<Expr> values; final boolean negated;
        InExpr(Expr t, List<Expr> v, boolean n) { target = t; values = v; negated = n; }
        @Override public Object eval(Map<String, Object> row) {
            Object t = target.eval(row);
            if (t == null) return null;
            for (Expr v : values) if (equalValues(t, v.eval(row))) return !negated;
            return negated;
        }
    }

    private static final class BetweenExpr implements Expr {
        final Expr target, low, high; final boolean negated;
        BetweenExpr(Expr t, Expr lo, Expr hi, boolean n) { target=t; low=lo; high=hi; negated=n; }
        @Override public Object eval(Map<String, Object> row) {
            Object t = target.eval(row), lo = low.eval(row), hi = high.eval(row);
            if (t == null || lo == null || hi == null) return null;
            boolean in = compareValues(t, lo) >= 0 && compareValues(t, hi) <= 0;
            return negated ? !in : in;
        }
    }

    /* ================================================================== */
    /*  Query AST                                                          */
    /* ================================================================== */
    private static final class UpdateQuery {
        String tableName;
        final Map<String, Expr> setItems = new LinkedHashMap<>(); // original-case col name -> expr
        Expr where;
    }

    /* ================================================================== */
    /*  Schema                                                             */
    /* ================================================================== */
    private static final class ColumnMeta {
        String name;
        String variableType;
        String checkExpression;
        boolean notNull, unique, autoIncrement, primaryKey;
        int byteSize, fieldOffset;
    }

    private static final class TableMeta {
        String name;
        Path dir, dataFile, pkHashFile, uniquesDir, pkIndexFile;
        List<ColumnMeta> columns = new ArrayList<>();
        ColumnMeta pkColumn;
        long lastAutoIncrement;
        long rowCount;
        int  rowBytes;

        ColumnMeta findColumn(String n) {
            for (ColumnMeta c : columns) if (c.name.equalsIgnoreCase(n)) return c;
            return null;
        }
        Path uniqueFile(ColumnMeta col) {
            return uniquesDir.resolve(col.name + "_unique.hash");
        }
    }

    /* ================================================================== */
    /*  Parser                                                             */
    /* ================================================================== */
    private static final class Parser {
        private final Reader r;
        Parser(String s) { r = new Reader(s); }

        UpdateQuery parse() {
            UpdateQuery q = new UpdateQuery();
            if (!r.tryKeyword("update")) return null;

            q.tableName = r.readIdentifier();
            if (q.tableName.isEmpty())
                throw new IllegalArgumentException("expected table name after UPDATE");

            if (!r.tryKeyword("set"))
                throw new IllegalArgumentException("expected SET after UPDATE table");

            while (true) {
                String col = r.readIdentifier();
                if (col.isEmpty())
                    throw new IllegalArgumentException("expected column name in SET");
                r.expect('=');
                Expr val = parseExpr();
                q.setItems.put(col, val);
                r.skipSpaces();
                if (r.match(',')) { r.advance(); continue; }
                break;
            }

            if (r.tryKeyword("where")) q.where = parseExpr();
            else if (r.hasMore())
                throw new IllegalArgumentException(
                        "unexpected trailing input at position " + r.position());
            return q;
        }

        private Expr parseExpr()   { return parseOr(); }

        private Expr parseOr() {
            Expr left = parseAnd();
            while (r.tryKeyword("or"))
                left = new BinaryExpr("OR", left, parseAnd());
            return left;
        }

        private Expr parseAnd() {
            Expr left = parseNot();
            while (r.tryKeyword("and"))
                left = new BinaryExpr("AND", left, parseNot());
            return left;
        }

        private Expr parseNot() {
            if (r.tryKeyword("not")) return new UnaryExpr("NOT", parseNot());
            return parseComparison();
        }

        private Expr parseComparison() {
            r.skipSpaces();
            Expr left;
            if (r.match('(')) {
                r.advance();
                left = parseExpr();
                r.expect(')');
            } else {
                left = parseAdditive();
            }

            if (r.tryKeyword("is")) {
                boolean neg = r.tryKeyword("not");
                if (!r.tryKeyword("null"))
                    throw new IllegalArgumentException("expected NULL after IS");
                return new IsNullExpr(left, neg);
            }

            int save = r.position();
            if (r.tryKeyword("not")) {
                if (r.tryKeyword("like"))    return new LikeExpr(left, parseAdditive(), true);
                if (r.tryKeyword("in"))      return parseIn(left, true);
                if (r.tryKeyword("between")) return parseBetween(left, true);
                r.position(save);
            }
            if (r.tryKeyword("like"))    return new LikeExpr(left, parseAdditive(), false);
            if (r.tryKeyword("in"))      return parseIn(left, false);
            if (r.tryKeyword("between")) return parseBetween(left, false);

            String op = r.tryOp();
            if (op != null) return new BinaryExpr(op, left, parseAdditive());
            return left;
        }

        private Expr parseIn(Expr left, boolean neg) {
            r.expect('(');
            List<Expr> vals = new ArrayList<>();
            while (true) {
                vals.add(parseAdditive());
                r.skipSpaces();
                if (r.match(',')) { r.advance(); continue; }
                break;
            }
            r.expect(')');
            return new InExpr(left, vals, neg);
        }

        private Expr parseBetween(Expr left, boolean neg) {
            Expr lo = parseAdditive();
            if (!r.tryKeyword("and"))
                throw new IllegalArgumentException("expected AND in BETWEEN");
            Expr hi = parseAdditive();
            return new BetweenExpr(left, lo, hi, neg);
        }

        private Expr parseAdditive() {
            Expr left = parseMultiplicative();
            while (true) {
                r.skipSpaces();
                int save = r.position();
                if (r.match('+')) { r.advance(); left = new ArithExpr("+", left, parseMultiplicative()); continue; }
                if (r.match('-')) { r.advance(); left = new ArithExpr("-", left, parseMultiplicative()); continue; }
                r.position(save); break;
            }
            return left;
        }

        private Expr parseMultiplicative() {
            Expr left = parseUnary();
            while (true) {
                r.skipSpaces();
                int save = r.position();
                if (r.match('*')) { r.advance(); left = new ArithExpr("*", left, parseUnary()); continue; }
                if (r.match('/')) { r.advance(); left = new ArithExpr("/", left, parseUnary()); continue; }
                r.position(save); break;
            }
            return left;
        }

        private Expr parseUnary() {
            r.skipSpaces();
            if (r.match('-')) { r.advance(); return new UnaryExpr("-", parseUnary()); }
            return parseOperand();
        }

        private Expr parseOperand() {
            r.skipSpaces();
            char c = r.peek();
            if (c == '\'' || c == '"')
                return new LiteralExpr(unescape(r.readValueToken().raw));

            if (Character.isDigit(c)) {
                Token t = r.readValueToken();
                String raw = t.raw;
                try {
                    if (raw.contains(".") || raw.contains("e") || raw.contains("E"))
                        return new LiteralExpr(Double.parseDouble(raw));
                    return new LiteralExpr(Long.parseLong(raw));
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("bad numeric literal: " + raw);
                }
            }

            r.skipSpaces();
            if (r.tryKeyword("null"))  return new LiteralExpr(null);
            if (r.tryKeyword("true"))  return new LiteralExpr(Boolean.TRUE);
            if (r.tryKeyword("false")) return new LiteralExpr(Boolean.FALSE);

            String id = r.readIdentifier();
            if (id.isEmpty())
                throw new IllegalArgumentException(
                        "expected value or column at position " + r.position());
            r.skipSpaces();
            if (r.match('.')) {
                r.advance();
                String col = r.readIdentifier();
                if (col.isEmpty())
                    throw new IllegalArgumentException("expected column after '" + id + ".'");
                return new ColumnRefExpr(id, col);
            }
            return new ColumnRefExpr(null, id);
        }
    }

    /* ================================================================== */
    /*  Executor                                                           */
    /* ================================================================== */
    private static final class PendingUpdate {
        long offset;
        Map<String, Object> oldRow;
        Map<String, Object> newRow;
        PendingUpdate(long o, Map<String, Object> a, Map<String, Object> b) {
            offset = o; oldRow = a; newRow = b;
        }
    }

    private static final class Executor {
        private final UpdateQuery q;
        Executor(UpdateQuery q) { this.q = q; }

        void execute() throws IOException {
            TableMeta meta = loadTableMeta(q.tableName);
            if (meta == null) {
                System.out.println("update error: table '" + q.tableName + "' not found");
                return;
            }

            /* -------- resolve SET columns ---------------------------- */
            Map<String, ColumnMeta> setColumns = new LinkedHashMap<>();
            Map<String, Expr> setExpressions = new LinkedHashMap<>();
            for (Map.Entry<String, Expr> entry : q.setItems.entrySet()) {
                String name = entry.getKey();
                ColumnMeta col = meta.findColumn(name);
                if (col == null) {
                    System.out.println("update error: unknown column '" + name + "'");
                    return;
                }

                // Resolve SET expressions using the schema's canonical column name.
                // SQL identifiers are case-insensitive, but q.setItems preserves
                // the spelling used by the user while metadata may use another case.
                String normalizedName = lower(col.name);
                if (setColumns.containsKey(normalizedName)) {
                    System.out.println("update error: column '" + col.name
                            + "' appears more than once in SET");
                    return;
                }
                setColumns.put(normalizedName, col);
                setExpressions.put(normalizedName, entry.getValue());
            }

            /* -------- find offsets ----------------------------------- */
            List<Long> offsets;
            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
                offsets = findRowOffsets(meta, raf);
            }
            if (offsets.isEmpty()) {
                System.out.println("0 row(s) updated");
                return;
            }

            /* -------- build & validate new rows ---------------------- */
            Set<Long> updateSet = new HashSet<>(offsets);
            List<PendingUpdate> pending = new ArrayList<>();

            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
                for (long off : offsets) {
                    Map<String, Object> oldRow = readRow(raf, off, meta);
                    Map<String, Object> newRow = new LinkedHashMap<>(oldRow);

                    for (ColumnMeta col : setColumns.values()) {
                        Object raw;
                        try {
                            Expr expression = setExpressions.get(lower(col.name));
                            if (expression == null) {
                                throw new IllegalStateException(
                                        "missing SET expression for column '" + col.name + "'");
                            }
                            raw = expression.eval(oldRow);
                        }
                        catch (IllegalArgumentException e) {
                            System.out.println("update error: " + e.getMessage());
                            return;
                        }
                        try {
                            Object val = coerceAndValidate(raw, col);
                            newRow.put(lower(col.name), val);
                        } catch (IllegalArgumentException e) {
                            System.out.println("update error (row at byte " + off + "): "
                                    + e.getMessage());
                            return;
                        }
                    }

                    for (ColumnMeta col : meta.columns) {
                        if (col.checkExpression == null) continue;
                        boolean ok;
                        try { ok = CheckEvaluator.evaluate(col.checkExpression, newRow); }
                        catch (IllegalArgumentException e) {
                            System.out.println("update error: invalid CHECK on column '"
                                    + col.name + "' : " + e.getMessage());
                            return;
                        }
                        if (!ok) {
                            System.out.println("update error (row at byte " + off
                                    + "): CHECK constraint failed on column '"
                                    + col.name + "' : check(" + col.checkExpression + ")");
                            return;
                        }
                    }

                    pending.add(new PendingUpdate(off, oldRow, newRow));
                }
            }

            /* -------- UNIQUE / PRIMARY KEY check -------------------- */
            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
                for (ColumnMeta col : meta.columns) {
                    if (!col.unique && !col.primaryKey) continue;
                    if (!setColumns.containsKey(lower(col.name))) continue;

                    // 1) no two rows in this batch get the same non-null value
                    Map<String, Long> seen = new HashMap<>();
                    for (PendingUpdate pu : pending) {
                        String norm = normalizeForHash(pu.newRow.get(lower(col.name)));
                        if (norm == null) continue;
                        Long other = seen.put(norm, pu.offset);
                        if (other != null) {
                            System.out.println("update error: UNIQUE constraint failed on column '"
                                    + col.name + "': two matched rows would both get '"
                                    + norm + "'");
                            return;
                        }
                    }

                    // 2) no new value matches an existing row outside this batch
                    Path hashFile = col.primaryKey ? meta.pkHashFile : meta.uniqueFile(col);
                    Map<Long, List<Long>> hash = loadHashFile(hashFile);
                    for (PendingUpdate pu : pending) {
                        String newNorm = normalizeForHash(pu.newRow.get(lower(col.name)));
                        String oldNorm = normalizeForHash(pu.oldRow.get(lower(col.name)));
                        if (Objects.equals(newNorm, oldNorm)) continue;
                        if (newNorm == null) continue;

                        long h = hashOf(newNorm);
                        List<Long> bucket = hash.get(h);
                        if (bucket == null) continue;
                        for (Long off : bucket) {
                            if (updateSet.contains(off)) continue;
                            String existing = readValueAtOffset(raf, off, col);
                            if (newNorm.equals(existing)) {
                                System.out.println("update error: UNIQUE constraint failed on column '"
                                        + col.name + "': value '" + newNorm
                                        + "' already exists");
                                return;
                            }
                        }
                    }
                }
            }

            /* -------- write rows ------------------------------------- */
            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "rw")) {
                for (PendingUpdate pu : pending) {
                    raf.seek(pu.offset);
                    for (ColumnMeta col : meta.columns) {
                        writeField(raf, col, pu.newRow.get(lower(col.name)));
                    }
                }
            }

            /* -------- update hash files ------------------------------ */
            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
                for (ColumnMeta col : meta.columns) {
                    if (!col.unique && !col.primaryKey) continue;
                    if (!setColumns.containsKey(lower(col.name))) continue;

                    Path hashFile = col.primaryKey ? meta.pkHashFile : meta.uniqueFile(col);
                    Map<Long, List<Long>> hash = loadHashFile(hashFile);

                    for (PendingUpdate pu : pending) {
                        String oldNorm = normalizeForHash(pu.oldRow.get(lower(col.name)));
                        String newNorm = normalizeForHash(pu.newRow.get(lower(col.name)));
                        if (Objects.equals(oldNorm, newNorm)) continue;

                        if (oldNorm != null) {
                            long hOld = hashOf(oldNorm);
                            List<Long> bucket = hash.get(hOld);
                            if (bucket != null) {
                                bucket.remove(pu.offset);
                                if (bucket.isEmpty()) hash.remove(hOld);
                            }
                        }
                        if (newNorm != null) {
                            long hNew = hashOf(newNorm);
                            List<Long> bucket = hash.get(hNew);
                            if (bucket == null) { bucket = new ArrayList<>(); hash.put(hNew, bucket); }
                            bucket.add(pu.offset);
                        }
                    }
                    saveHashFile(hashFile, hash);
                }
            }

            /* -------- update auto-increment if pk was touched -------- */
            if (meta.pkColumn != null
                    && setColumns.containsKey(lower(meta.pkColumn.name))) {
                long max = recomputeMaxPk(meta);
                if (max > meta.lastAutoIncrement) meta.lastAutoIncrement = max;
                savePkIndex(meta);
            }

            System.out.println(pending.size() + " row(s) updated in table " + meta.name);
        }

        // ----- index-aware row discovery -----
        private List<Long> findRowOffsets(TableMeta meta, RandomAccessFile raf) throws IOException {
            List<Long> out = new ArrayList<>();
            if (q.where == null) {
                long n = raf.length() / meta.rowBytes;
                for (long i = 0; i < n; i++) out.add(i * meta.rowBytes);
                return out;
            }

            for (Expr conjunct : flattenAnd(q.where)) {
                if (meta.pkColumn != null) {
                    Object v = extractEqLiteral(conjunct, meta.pkColumn);
                    if (v != null) {
                        List<Long> offs = lookupByHash(meta.pkHashFile, v);
                        if (offs != null) {
                            for (long off : offs) {
                                Map<String, Object> row = readRow(raf, off, meta);
                                if (isTruthy(q.where.eval(row))) out.add(off);
                            }
                            return out;
                        }
                    }
                }
                for (ColumnMeta col : meta.columns) {
                    if (!col.unique) continue;
                    Object v = extractEqLiteral(conjunct, col);
                    if (v != null) {
                        List<Long> offs = lookupByHash(meta.uniqueFile(col), v);
                        if (offs != null) {
                            for (long off : offs) {
                                Map<String, Object> row = readRow(raf, off, meta);
                                if (isTruthy(q.where.eval(row))) out.add(off);
                            }
                            return out;
                        }
                    }
                }
            }

            // Full scan
            long n = raf.length() / meta.rowBytes;
            for (long i = 0; i < n; i++) {
                long off = i * meta.rowBytes;
                Map<String, Object> row = readRow(raf, off, meta);
                if (isTruthy(q.where.eval(row))) out.add(off);
            }
            return out;
        }

        private Object extractEqLiteral(Expr e, ColumnMeta col) {
            if (!(e instanceof BinaryExpr)) return null;
            BinaryExpr be = (BinaryExpr) e;
            if (!"=".equals(be.op)) return null;

            if (be.left instanceof ColumnRefExpr && be.right instanceof LiteralExpr) {
                ColumnRefExpr cr = (ColumnRefExpr) be.left;
                if (cr.column.equalsIgnoreCase(col.name))
                    return ((LiteralExpr) be.right).value;
            }
            if (be.right instanceof ColumnRefExpr && be.left instanceof LiteralExpr) {
                ColumnRefExpr cr = (ColumnRefExpr) be.right;
                if (cr.column.equalsIgnoreCase(col.name))
                    return ((LiteralExpr) be.left).value;
            }
            return null;
        }

        private static List<Expr> flattenAnd(Expr e) {
            List<Expr> out = new ArrayList<>();
            flattenAndRec(e, out);
            return out;
        }
        private static void flattenAndRec(Expr e, List<Expr> out) {
            if (e instanceof BinaryExpr && "AND".equals(((BinaryExpr) e).op)) {
                flattenAndRec(((BinaryExpr) e).left, out);
                flattenAndRec(((BinaryExpr) e).right, out);
            } else {
                out.add(e);
            }
        }
    }

    /* ================================================================== */
    /*  Value validation / coercion                                        */
    /* ================================================================== */
    private static Object coerceAndValidate(Object raw, ColumnMeta col) {
        if (raw == null) {
            if (col.notNull)
                throw new IllegalArgumentException("column '" + col.name
                        + "' is NOT NULL but NULL was supplied");
            return null;
        }

        String type = col.variableType;
        String low  = type.toLowerCase(Locale.ROOT);

        if (low.equals("numeric")) {
            if (raw instanceof Long) return raw;
            if (raw instanceof Number) {
                double d = ((Number) raw).doubleValue();
                if (d != Math.floor(d))
                    throw new IllegalArgumentException("column '" + col.name
                            + "' expects NUMERIC but got fractional value " + raw);
                if (d < Long.MIN_VALUE || d > Long.MAX_VALUE)
                    throw new IllegalArgumentException("value out of range for column '"
                            + col.name + "': " + raw);
                return (long) d;
            }
            if (raw instanceof String) {
                try { return Long.parseLong((String) raw); }
                catch (NumberFormatException e) {
                    throw new IllegalArgumentException("column '" + col.name
                            + "' expects NUMERIC but got '" + raw + "'");
                }
            }
            throw new IllegalArgumentException("column '" + col.name
                    + "' expects NUMERIC but got " + raw.getClass().getSimpleName());
        }

        if (low.equals("decimal")) {
            if (raw instanceof Number) return ((Number) raw).doubleValue();
            if (raw instanceof String) {
                try { return Double.parseDouble((String) raw); }
                catch (NumberFormatException e) {
                    throw new IllegalArgumentException("column '" + col.name
                            + "' expects DECIMAL but got '" + raw + "'");
                }
            }
            throw new IllegalArgumentException("column '" + col.name
                    + "' expects DECIMAL but got " + raw.getClass().getSimpleName());
        }

        if (low.startsWith("string")) {
            String s = raw.toString();
            int len = s.getBytes(StandardCharsets.UTF_8).length;
            if (len > col.byteSize)
                throw new IllegalArgumentException("value is too long for column '"
                        + col.name + "' (max " + col.byteSize
                        + " bytes, got " + len + ")");
            return s;
        }

        String s = raw.toString();

        if (low.equals("date")) {
            if (!s.matches("\\d{4}-\\d{2}-\\d{2}"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects DATE yyyy-MM-dd but got " + s);
            try { LocalDate.parse(s, DATE_FORMAT); }
            catch (DateTimeParseException e) {
                throw new IllegalArgumentException("invalid DATE for column '"
                        + col.name + "': " + s);
            }
            return s;
        }

        if (low.equals("time")) {
            if (!s.matches("\\d{2}[-:]\\d{2}[-:]\\d{2}"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects TIME hh-mm-ss but got " + s);
            try { LocalTime.parse(s.replace('-', ':'), TIME_FORMAT); }
            catch (DateTimeParseException e) {
                throw new IllegalArgumentException("invalid TIME for column '"
                        + col.name + "': " + s);
            }
            return s;
        }

        if (low.equals("datetime")) {
            if (!s.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}[-:]\\d{2}[-:]\\d{2}"))
                throw new IllegalArgumentException("column '" + col.name
                        + "' expects DATETIME yyyy-MM-dd hh-mm-ss but got " + s);
            try {
                LocalDate.parse(s.substring(0, 10), DATE_FORMAT);
                LocalTime.parse(s.substring(11).replace('-', ':'), TIME_FORMAT);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("invalid DATETIME for column '"
                        + col.name + "': " + s);
            }
            return s;
        }

        throw new IllegalArgumentException("column '" + col.name
                + "' has unknown variable type: " + type);
    }

    /* ================================================================== */
    /*  Binary row I/O (same layout as InsertInstruction)                  */
    /* ================================================================== */
    private static Map<String, Object> readRow(RandomAccessFile raf, long offset, TableMeta meta)
            throws IOException {
        raf.seek(offset);
        Map<String, Object> row = new LinkedHashMap<>();
        for (ColumnMeta col : meta.columns) {
            row.put(lower(col.name), readField(raf, col));
        }
        return row;
    }

    private static Object readField(RandomAccessFile raf, ColumnMeta col) throws IOException {
        String low = col.variableType.toLowerCase(Locale.ROOT);
        if (low.equals("numeric")) {
            long v = raf.readLong();
            return v == NULL_LONG ? null : v;
        }
        if (low.equals("decimal")) {
            double d = raf.readDouble();
            return Double.isNaN(d) ? null : d;
        }
        byte[] buf = new byte[col.byteSize];
        raf.readFully(buf);
        int len = 0;
        while (len < buf.length && buf[len] != 0) len++;
        if (len == 0) return null;
        return new String(buf, 0, len, StandardCharsets.UTF_8);
    }

    private static void writeField(RandomAccessFile raf, ColumnMeta col, Object val)
            throws IOException {
        String low = col.variableType.toLowerCase(Locale.ROOT);
        if (low.equals("numeric")) {
            raf.writeLong(val == null ? NULL_LONG : ((Number) val).longValue());
            return;
        }
        if (low.equals("decimal")) {
            raf.writeDouble(val == null ? Double.NaN : ((Number) val).doubleValue());
            return;
        }
        byte[] buf = new byte[col.byteSize];
        if (val != null) {
            byte[] s = val.toString().getBytes(StandardCharsets.UTF_8);
            System.arraycopy(s, 0, buf, 0, Math.min(s.length, buf.length));
        }
        raf.write(buf);
    }

    private static String readValueAtOffset(RandomAccessFile raf, long byteOffset, ColumnMeta col)
            throws IOException {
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

    /* ================================================================== */
    /*  Hash file / index persistence                                      */
    /* ================================================================== */
    @SuppressWarnings("unchecked")
    private static Map<Long, List<Long>> loadHashFile(Path file) {
        if (file == null || !Files.exists(file)) return new HashMap<>();
        try {
            if (Files.size(file) == 0) return new HashMap<>();
            try (ObjectInputStream in = new ObjectInputStream(
                    new BufferedInputStream(Files.newInputStream(file)))) {
                Object o = in.readObject();
                if (o instanceof Map) return (Map<Long, List<Long>>) o;
            }
        } catch (IOException | ClassNotFoundException e) {
            System.out.println("warning: could not read hash index '" + file + "' : " + e.getMessage());
        }
        return new HashMap<>();
    }

    private static void saveHashFile(Path file, Map<Long, List<Long>> map) throws IOException {
        Files.createDirectories(file.getParent());
        try (ObjectOutputStream out = new ObjectOutputStream(
                new BufferedOutputStream(Files.newOutputStream(file)))) {
            out.writeObject(map);
        }
    }

    private static List<Long> lookupByHash(Path file, Object key) {
        if (key == null) return null;
        Map<Long, List<Long>> map = loadHashFile(file);
        if (map.isEmpty()) return null;
        List<Long> bucket = map.get(hashOf(normalizeForHash(key)));
        return bucket == null ? null : new ArrayList<>(bucket);
    }

    private static void savePkIndex(TableMeta meta) throws IOException {
        String content = "currentIndex:" + meta.lastAutoIncrement + ";\n"
                       + "lastAutoIncrement:" + meta.lastAutoIncrement + ";\n"
                       + "rowCount:" + meta.rowCount + ";\n"
                       + "each_row_bytes:" + meta.rowBytes + ";\n";
        Files.write(meta.pkIndexFile, content.getBytes(StandardCharsets.UTF_8));
    }

    private static long recomputeMaxPk(TableMeta meta) throws IOException {
        long max = 0;
        try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
            long n = raf.length() / meta.rowBytes;
            for (long i = 0; i < n; i++) {
                raf.seek(i * meta.rowBytes + meta.pkColumn.fieldOffset);
                long v = raf.readLong();
                if (v != NULL_LONG && v > max) max = v;
            }
        }
        return max;
    }

    /* ================================================================== */
    /*  Table meta loader                                                  */
    /* ================================================================== */
    private static TableMeta loadTableMeta(String tableName) throws IOException {
        TableMeta m = new TableMeta();
        m.name = tableName;
        m.dir = Paths.get("tablesFolder", tableName);
        Path props = m.dir.resolve(tableName + "_properties.txt");
        m.dataFile = m.dir.resolve(tableName + "_data.txt");
        Path indexesDir = m.dir.resolve("indexes");
        m.uniquesDir = m.dir.resolve("uniques");
        m.pkHashFile = indexesDir.resolve(tableName + "_primaryKey.hash");
        m.pkIndexFile = indexesDir.resolve(tableName + "_primaryKeyIndex.txt");

        if (!Files.isDirectory(m.dir) || !Files.exists(props)) return null;

        for (String raw : Files.readAllLines(props, StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            Matcher mm = PROPERTY_LINE.matcher(line);
            if (!mm.matches()) continue;
            ColumnMeta c = new ColumnMeta();
            c.name = mm.group(2).trim();
            c.variableType = mm.group(3).trim();
            c.byteSize = byteSizeOf(c.variableType);
            if (c.byteSize <= 0) c.byteSize = 255;
            String props2 = mm.group(4).trim();
            if (!props2.isEmpty()) {
                for (String p : splitTopLevel(props2, ',')) {
                    String prop = p.trim();
                    String low = prop.toLowerCase(Locale.ROOT);
                    if (low.equals("not null")) c.notNull = true;
                    else if (low.equals("unique")) c.unique = true;
                    else if (low.equals("auto increment")) c.autoIncrement = true;
                    else if (low.equals("primary key")) c.primaryKey = true;
                    else if (low.startsWith("check")) {
                        int open = prop.indexOf('(');
                        int close = prop.lastIndexOf(')');
                        if (open >= 0 && close > open)
                            c.checkExpression = prop.substring(open + 1, close).trim();
                    }
                }
            }
            m.columns.add(c);
        }
        int off = 0;
        for (ColumnMeta c : m.columns) { c.fieldOffset = off; off += c.byteSize; }
        m.rowBytes = off;

        for (ColumnMeta c : m.columns) if (c.primaryKey) { m.pkColumn = c; break; }
        if (m.pkColumn == null)
            for (ColumnMeta c : m.columns) if (c.autoIncrement) { m.pkColumn = c; break; }

        if (Files.exists(m.dataFile))
            m.rowCount = Files.size(m.dataFile) / m.rowBytes;

        if (Files.exists(m.pkIndexFile)) {
            for (String line : Files.readAllLines(m.pkIndexFile, StandardCharsets.UTF_8)) {
                line = line.trim();
                if (line.isEmpty()) continue;
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String k = line.substring(0, colon).trim();
                String v = line.substring(colon + 1).replace(";", "").trim();
                if (k.equals("lastAutoIncrement") || k.equals("currentIndex")) {
                    try { m.lastAutoIncrement = Long.parseLong(v); } catch (NumberFormatException ignore) {}
                }
            }
        }
        return m;
    }

    private static int byteSizeOf(String type) {
        if (type == null) return 0;
        Matcher mm = STRING_TYPE.matcher(type.trim());
        if (mm.matches()) {
            try { return Integer.parseInt(mm.group(1)); } catch (NumberFormatException e) { return 0; }
        }
        switch (type.trim().toLowerCase(Locale.ROOT)) {
            case "numeric":  return 8;
            case "decimal":  return 8;
            case "date":     return 10;
            case "time":     return 8;
            case "datetime": return 19;
            case "string":   return 255;
            default:         return 0;
        }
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

    /* ================================================================== */
    /*  Value helpers                                                      */
    /* ================================================================== */
    private static String lower(String s) { return s == null ? null : s.toLowerCase(Locale.ROOT); }

    private static long hashOf(String s) {
        long h = 1125899906842597L;
        for (int i = 0; i < s.length(); i++) h = 31L * h + s.charAt(i);
        return h;
    }

    private static String normalizeForHash(Object v) {
        if (v == null) return null;
        if (v instanceof Double) {
            double d = (Double) v;
            if (Double.isNaN(d)) return null;
            return canonicalDouble(d);
        }
        return v.toString();
    }

    private static String canonicalDouble(double d) {
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
    }

    private static Boolean toBool(Object v) {
        if (v == null) return null;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number)  return ((Number) v).doubleValue() != 0;
        if (v instanceof String)  return !((String) v).isEmpty();
        return Boolean.TRUE;
    }
    private static boolean isTruthy(Object v) {
        Boolean b = toBool(v);
        return b != null && b;
    }
    private static Object evalCompare(String op, Object l, Object r) {
        if (l == null || r == null) return null;
        switch (op) {
            case "=":  return equalValues(l, r);
            case "<>": return !equalValues(l, r);
            case "<":  return compareValues(l, r) < 0;
            case ">":  return compareValues(l, r) > 0;
            case "<=": return compareValues(l, r) <= 0;
            case ">=": return compareValues(l, r) >= 0;
            default: throw new IllegalArgumentException("unknown op: " + op);
        }
    }
    private static boolean equalValues(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number && b instanceof Number) return compareValues(a, b) == 0;
        return a.toString().equals(b.toString());
    }
    private static int compareValues(Object a, Object b) {
        if (a instanceof Number && b instanceof Number)
            return Double.compare(((Number) a).doubleValue(), ((Number) b).doubleValue());
        if (a instanceof Boolean && b instanceof Boolean)
            return Boolean.compare((Boolean) a, (Boolean) b);
        return a.toString().compareTo(b.toString());
    }
    private static boolean likeMatch(String s, String pattern) {
        StringBuilder re = new StringBuilder("^");
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '%') re.append(".*");
            else if (c == '_') re.append(".");
            else if (c == '\\' && i + 1 < pattern.length()) {
                i++; re.append(Pattern.quote(String.valueOf(pattern.charAt(i))));
            } else re.append(Pattern.quote(String.valueOf(c)));
        }
        re.append("$");
        return s.matches(re.toString());
    }
    private static String unescape(String raw) {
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
                    case '\\': sb.append('\\'); i++; continue;
                    case '\'': sb.append('\''); i++; continue;
                    case '"':  sb.append('"');  i++; continue;
                    default:   sb.append(n);    i++; continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /* ================================================================== */
    /*  CHECK expression evaluator (same semantics as InsertInstruction)   */
    /* ================================================================== */
    private static final class CheckEvaluator {
        private static final String IDENT = "ident", NUMBER = "number", STRING = "string",
                KW = "kw", OP = "op", LPAREN = "(", RPAREN = ")", COMMA = ",";

        private static final class Tok {
            final String kind, text;
            Tok(String k, String t) { kind = k; text = t; }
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
                if (c == ',') { toks.add(new Tok(COMMA, ","));  i++; continue; }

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
                    String low = word.toLowerCase(Locale.ROOT);
                    if (low.equals("and") || low.equals("or") || low.equals("not")
                            || low.equals("is") || low.equals("in") || low.equals("null")
                            || low.equals("true") || low.equals("false") || low.equals("like")) {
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
        private boolean peekKw(String w) { return peekKwAt(0, w); }
        private boolean peekKwAt(int off, String word) {
            int idx = p + off;
            return idx < toks.size() && KW.equals(toks.get(idx).kind)
                    && toks.get(idx).text.equalsIgnoreCase(word);
        }
        private void expectKw(String w) {
            if (!matchKw(w))
                throw new IllegalArgumentException("expected '" + w + "' in CHECK expression");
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

    /* ================================================================== */
    /*  Public entry point                                                 */
    /* ================================================================== */
    public static boolean updateInstructionFamily(String commandInp) {
        if (commandInp == null || commandInp.trim().isEmpty()) return false;
        try {
            UpdateQuery q = new Parser(commandInp).parse();
            if (q == null) return false;
            new Executor(q).execute();
            return true;
        } catch (IllegalArgumentException e) {
            System.out.println("update syntax error: " + e.getMessage());
            return true;
        } catch (IOException e) {
            System.out.println("update io error: " + e.getMessage());
            return true;
        } catch (Exception e) {
            System.out.println("update error: " + e);
            return true;
        }
    }
}