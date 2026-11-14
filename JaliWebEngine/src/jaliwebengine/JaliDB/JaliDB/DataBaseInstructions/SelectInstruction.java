package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SELECT instruction family.
 *
 * Supported syntax
 *   SELECT [DISTINCT] items FROM source [alias]
 *     [ [INNER|LEFT|RIGHT|CROSS] JOIN source [alias] [ON expr] ]...
 *     [WHERE expr]
 *     [ORDER BY expr [ASC|DESC], ...]
 *     [LIMIT n [OFFSET m]]
 *
 * Items:  *,  alias.*,  expr [AS alias]
 *         COUNT(*), COUNT(expr), SUM/AVG/MIN/MAX(expr)  (global aggregates only)
 *
 * Expressions support:  =, <>, <, >, <=, >=, AND, OR, NOT,
 *                       IS [NOT] NULL, [NOT] LIKE, [NOT] IN (...), [NOT] BETWEEN a AND b
 *
 * Index usage
 *   - `WHERE pk  = literal`      -> primary-key hash file (direct byte-offset lookup)
 *   - `WHERE ucol = literal`     -> per-column unique hash file
 *   - `JOIN ... ON inner.pk = outer.value` or on an indexed unique column
 *                               -> inner side probed via its hash file
 *   - otherwise full scan of <table>_data.txt
 */
public class SelectInstruction {

    private static final long NULL_LONG   = Long.MIN_VALUE;
    private static final Pattern STRING_TYPE = Pattern.compile(
            "^string\\s*\\(\\s*(\\d+)\\s*\\)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROPERTY_LINE = Pattern.compile(
            "^\\s*column::(\\d+)\\s*;\\s*name::([^;]+)\\s*;\\s*variableType::([^;]+)\\s*;\\s*properties::\\[(.*)\\]\\s*;?\\s*$");

    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "from", "where", "order", "limit", "offset", "inner", "left", "right",
            "join", "on", "cross", "as", "and", "or", "not", "is", "in", "like",
            "between", "null", "true", "false", "asc", "desc", "distinct"));

    /* ------------------------------------------------------------------ */
    /*  Table metadata                                                     */
    /* ------------------------------------------------------------------ */
    private static final class ColumnMeta {
        String name;
        String variableType;
        boolean notNull, unique, autoIncrement, primaryKey;
        int byteSize, fieldOffset;
    }

    private static final class TableMeta {
        String name;
        Path dir, dataFile, pkHashFile, uniquesDir;
        List<ColumnMeta> columns = new ArrayList<>();
        ColumnMeta pkColumn;
        long rowCount;
        int  rowBytes;

        ColumnMeta findColumn(String n) {
            for (ColumnMeta c : columns) if (c.name.equalsIgnoreCase(n)) return c;
            return null;
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Row                                                                */
    /* ------------------------------------------------------------------ */
    private static final class Row {
        // keys are "alias.column"; unqualified access searches for the suffix
        final Map<String, Object> values = new LinkedHashMap<>();
        final Set<String> presentAliases = new HashSet<>();
    }

    /* ------------------------------------------------------------------ */
    /*  Reader / Token                                                     */
    /* ------------------------------------------------------------------ */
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
        char peek()  { return pos < s.length() ? s.charAt(pos) : '\0'; }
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

        // Identifier without dot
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
                if (Character.isWhitespace(ch) || ch == ',' || ch == ')' || ch == '(') break;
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

    /* ------------------------------------------------------------------ */
    /*  Expression AST                                                     */
    /* ------------------------------------------------------------------ */
    private interface Expr { Object eval(Row row); }

    private static final class LiteralExpr implements Expr {
        final Object value;
        LiteralExpr(Object v) { this.value = v; }
        @Override public Object eval(Row r) { return value; }
    }

    private static final class ColumnRefExpr implements Expr {
        final String alias, column;
        ColumnRefExpr(String a, String c) { this.alias = a; this.column = c; }
        @Override public Object eval(Row r) {
            if (alias != null) {
                String key = alias + "." + column;
                for (Map.Entry<String, Object> e : r.values.entrySet())
                    if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
                throw new IllegalArgumentException("unknown column: " + key);
            }
            Object found = null;
            boolean present = false, multiple = false;
            for (Map.Entry<String, Object> e : r.values.entrySet()) {
                String k = e.getKey();
                int dot = k.lastIndexOf('.');
                if (dot >= 0 && k.substring(dot + 1).equalsIgnoreCase(column)) {
                    if (present) { multiple = true; break; }
                    found = e.getValue();
                    present = true;
                }
            }
            if (multiple) throw new IllegalArgumentException("ambiguous column: " + column);
            if (!present) throw new IllegalArgumentException("unknown column: " + column);
            return found;
        }
    }

    private static final class BinaryExpr implements Expr {
        final String op;
        final Expr left, right;
        BinaryExpr(String op, Expr l, Expr r) { this.op = op; this.left = l; this.right = r; }
        @Override public Object eval(Row row) {
            if ("AND".equals(op)) {
                Boolean l = toBool(left.eval(row));
                if (Boolean.FALSE.equals(l)) return Boolean.FALSE;
                Boolean r = toBool(right.eval(row));
                if (Boolean.FALSE.equals(r)) return Boolean.FALSE;
                if (l == null || r == null) return null;
                return Boolean.TRUE;
            }
            if ("OR".equals(op)) {
                Boolean l = toBool(left.eval(row));
                if (Boolean.TRUE.equals(l)) return Boolean.TRUE;
                Boolean r = toBool(right.eval(row));
                if (Boolean.TRUE.equals(r)) return Boolean.TRUE;
                if (l == null || r == null) return null;
                return Boolean.FALSE;
            }
            return evalCompare(op, left.eval(row), right.eval(row));
        }
    }

    private static final class UnaryExpr implements Expr {
        final String op;
        final Expr e;
        UnaryExpr(String op, Expr e) { this.op = op; this.e = e; }
        @Override public Object eval(Row row) {
            Object v = e.eval(row);
            if ("NOT".equals(op)) {
                Boolean b = toBool(v);
                return b == null ? null : !b;
            }
            return v;
        }
    }

    private static final class IsNullExpr implements Expr {
        final Expr e; final boolean negated;
        IsNullExpr(Expr e, boolean n) { this.e = e; this.negated = n; }
        @Override public Object eval(Row row) {
            boolean isNull = e.eval(row) == null;
            return negated ? !isNull : isNull;
        }
    }

    private static final class LikeExpr implements Expr {
        final Expr target, pattern; final boolean negated;
        LikeExpr(Expr t, Expr p, boolean n) { target = t; pattern = p; negated = n; }
        @Override public Object eval(Row row) {
            Object t = target.eval(row), p = pattern.eval(row);
            if (t == null || p == null) return null;
            boolean m = likeMatch(t.toString(), p.toString());
            return negated ? !m : m;
        }
    }

    private static final class InExpr implements Expr {
        final Expr target; final List<Expr> values; final boolean negated;
        InExpr(Expr t, List<Expr> v, boolean n) { target = t; values = v; negated = n; }
        @Override public Object eval(Row row) {
            Object t = target.eval(row);
            if (t == null) return null;
            for (Expr v : values) if (equalValues(t, v.eval(row))) return !negated;
            return negated;
        }
    }

    private static final class BetweenExpr implements Expr {
        final Expr target, low, high; final boolean negated;
        BetweenExpr(Expr t, Expr lo, Expr hi, boolean n) { target=t; low=lo; high=hi; negated=n; }
        @Override public Object eval(Row row) {
            Object t = target.eval(row), lo = low.eval(row), hi = high.eval(row);
            if (t == null || lo == null || hi == null) return null;
            boolean in = compareValues(t, lo) >= 0 && compareValues(t, hi) <= 0;
            return negated ? !in : in;
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Query AST                                                          */
    /* ------------------------------------------------------------------ */
    private enum AggFn { COUNT, SUM, AVG, MIN, MAX }

    private static final class SelectItem {
        String alias;
        boolean star;
        String starTable;
        Expr expr;
        AggFn aggFn;
        boolean aggStar;
    }

    private static final class Source { String table, alias; }

    private static final class JoinClause {
        String type; // INNER, LEFT, RIGHT, CROSS
        Source source;
        Expr on;
    }

    private static final class OrderByItem {
        Expr expr; boolean desc;
    }

    private static final class SelectQuery {
        boolean distinct;
        List<SelectItem> items = new ArrayList<>();
        Source from;
        List<JoinClause> joins = new ArrayList<>();
        Expr where;
        List<OrderByItem> orderBy = new ArrayList<>();
        long limit = -1, offset = 0;

        boolean isAggregate() {
            for (SelectItem it : items) if (it.aggFn != null) return true;
            return false;
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Parser                                                             */
    /* ------------------------------------------------------------------ */
    private static final class Parser {
        private final Reader r;
        Parser(String s) { r = new Reader(s); }

        SelectQuery parse() {
            SelectQuery q = new SelectQuery();
            if (!r.tryKeyword("select")) return null;
            if (r.tryKeyword("distinct")) q.distinct = true;

            while (true) {
                q.items.add(parseSelectItem());
                r.skipSpaces();
                if (r.match(',')) { r.advance(); continue; }
                break;
            }

            if (!r.tryKeyword("from"))
                throw new IllegalArgumentException("expected FROM");

            q.from = parseSource();

            while (true) {
                r.skipSpaces();
                int save = r.position();
                String type = null;
                if (r.tryKeyword("inner")) type = "INNER";
                else if (r.tryKeyword("left"))  type = "LEFT";
                else if (r.tryKeyword("right")) type = "RIGHT";
                else if (r.tryKeyword("cross")) type = "CROSS";
                else if (r.peekKeyword("join")) type = "INNER";

                if (type == null) { r.position(save); break; }
                if (!r.tryKeyword("join")) { r.position(save); break; }

                JoinClause j = new JoinClause();
                j.type = type;
                j.source = parseSource();
                if (!"CROSS".equals(type)) {
                    if (!r.tryKeyword("on"))
                        throw new IllegalArgumentException("expected ON after JOIN");
                    j.on = parseExpr();
                }
                q.joins.add(j);
            }

            if (r.tryKeyword("where")) q.where = parseExpr();

            if (r.tryKeyword("order")) {
                if (!r.tryKeyword("by"))
                    throw new IllegalArgumentException("expected BY after ORDER");
                while (true) {
                    OrderByItem ob = new OrderByItem();
                    ob.expr = parseOperand();
                    r.skipSpaces();
                    if (r.tryKeyword("asc"))  ob.desc = false;
                    else if (r.tryKeyword("desc")) ob.desc = true;
                    q.orderBy.add(ob);
                    if (r.match(',')) { r.advance(); continue; }
                    break;
                }
            }

            if (r.tryKeyword("limit")) {
                Token t = r.readValueToken();
                q.limit = parseLong(t.raw, "LIMIT");
                if (r.tryKeyword("offset")) {
                    Token o = r.readValueToken();
                    q.offset = parseLong(o.raw, "OFFSET");
                }
            } else if (r.tryKeyword("offset")) {
                Token o = r.readValueToken();
                q.offset = parseLong(o.raw, "OFFSET");
            }
            return q;
        }

        private long parseLong(String s, String what) {
            try { return Long.parseLong(s); }
            catch (NumberFormatException e) {
                throw new IllegalArgumentException(what + " must be a number");
            }
        }

        private SelectItem parseSelectItem() {
            SelectItem it = new SelectItem();
            r.skipSpaces();
            int save = r.position();

            // '*'
            if (r.match('*')) { r.advance(); it.star = true; return it; }

            // 'alias.*'  vs  'alias.col'
            String id = r.readIdentifier();
            r.skipSpaces();
            if (!id.isEmpty() && r.match('.')) {
                r.advance();
                if (r.match('*')) {
                    r.advance();
                    it.star = true;
                    it.starTable = id;
                    return it;
                }
                r.position(save);
            } else {
                r.position(save);
            }

            // Aggregates
            int beforeAgg = r.position();
            for (AggFn fn : AggFn.values()) {
                if (!r.tryKeyword(fn.name())) continue;
                r.skipSpaces();
                if (!r.match('(')) { r.position(beforeAgg); break; }
                r.advance();
                it.aggFn = fn;
                r.skipSpaces();
                if (r.match('*')) {
                    if (fn != AggFn.COUNT)
                        throw new IllegalArgumentException(fn + "(*) is not allowed");
                    r.advance();
                    it.aggStar = true;
                } else {
                    it.expr = parseOperand();
                }
                r.expect(')');
                if (r.tryKeyword("as")) it.alias = r.readIdentifier();
                return it;
            }

            // Ordinary expression
            it.expr = parseExpr();
            if (r.tryKeyword("as")) it.alias = r.readIdentifier();
            return it;
        }

        private Source parseSource() {
            Source s = new Source();
            s.table = r.readIdentifier();
            if (s.table.isEmpty())
                throw new IllegalArgumentException("expected table name");
            r.skipSpaces();
            if (r.tryKeyword("as")) {
                s.alias = r.readIdentifier();
            } else {
                int save = r.position();
                String id = r.readIdentifier();
                if (id.isEmpty() || RESERVED.contains(id.toLowerCase(Locale.ROOT))) {
                    r.position(save);
                } else {
                    s.alias = id;
                }
            }
            if (s.alias == null) s.alias = s.table;
            return s;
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
            return parsePrimary();
        }

        private Expr parsePrimary() {
            r.skipSpaces();
            Expr left;
            if (r.match('(')) {
                r.advance();
                left = parseExpr();
                r.expect(')');
            } else {
                left = parseOperand();
            }

            if (r.tryKeyword("is")) {
                boolean neg = r.tryKeyword("not");
                if (!r.tryKeyword("null"))
                    throw new IllegalArgumentException("expected NULL after IS");
                return new IsNullExpr(left, neg);
            }

            boolean neg = false;
            r.skipSpaces();
            int save = r.position();
            if (r.tryKeyword("not")) {
                if (r.tryKeyword("like"))   return new LikeExpr(left, parseOperand(), true);
                if (r.tryKeyword("in"))     return parseIn(left, true);
                if (r.tryKeyword("between"))return parseBetween(left, true);
                r.position(save);
            }
            if (r.tryKeyword("like"))    return new LikeExpr(left, parseOperand(), false);
            if (r.tryKeyword("in"))      return parseIn(left, false);
            if (r.tryKeyword("between")) return parseBetween(left, false);

            String op = r.tryOp();
            if (op != null) return new BinaryExpr(op, left, parseOperand());
            return left;
        }

        private Expr parseIn(Expr left, boolean neg) {
            r.expect('(');
            List<Expr> vals = new ArrayList<>();
            while (true) {
                vals.add(parseOperand());
                r.skipSpaces();
                if (r.match(',')) { r.advance(); continue; }
                break;
            }
            r.expect(')');
            return new InExpr(left, vals, neg);
        }

        private Expr parseBetween(Expr left, boolean neg) {
            Expr lo = parseOperand();
            if (!r.tryKeyword("and"))
                throw new IllegalArgumentException("expected AND in BETWEEN");
            Expr hi = parseOperand();
            return new BetweenExpr(left, lo, hi, neg);
        }

        private Expr parseOperand() {
            r.skipSpaces();
            char c = r.peek();
            if (c == '\'' || c == '"') {
                return new LiteralExpr(unescape(r.readValueToken().raw));
            }
            if (c == '-' || Character.isDigit(c)) {
                int save = r.position();
                String sign = "";
                if (c == '-') { r.advance(); sign = "-"; }
                Token t = r.readValueToken();
                String raw = sign + t.raw;
                try {
                    if (raw.contains(".") || raw.contains("e") || raw.contains("E"))
                        return new LiteralExpr(Double.parseDouble(raw));
                    return new LiteralExpr(Long.parseLong(raw));
                } catch (NumberFormatException e) { r.position(save); }
            }
            r.skipSpaces();
            if (r.tryKeyword("null"))  return new LiteralExpr(null);
            if (r.tryKeyword("true"))  return new LiteralExpr(Boolean.TRUE);
            if (r.tryKeyword("false")) return new LiteralExpr(Boolean.FALSE);

            String id = r.readIdentifier();
            if (id.isEmpty())
                throw new IllegalArgumentException("expected value or column at " + r.position());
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

    /* ------------------------------------------------------------------ */
    /*  Executor                                                           */
    /* ------------------------------------------------------------------ */
    private static final class Executor {
        private final SelectQuery q;
        private final Map<String, TableMeta> tables = new LinkedHashMap<>();

        Executor(SelectQuery q) { this.q = q; }

        void execute() throws IOException {
            loadTable(q.from);
            for (JoinClause j : q.joins) loadTable(j.source);

            List<Row> rows = executeFromJoin();

            if (q.where != null) {
                List<Row> f = new ArrayList<>();
                for (Row r : rows) if (isTruthy(q.where.eval(r))) f.add(r);
                rows = f;
            }

            List<String> headers;
            List<List<Object>> outRows;

            if (q.isAggregate()) {
                headers = new ArrayList<>();
                outRows = new ArrayList<>();
                List<Object> agg = computeAggregates(rows);
                for (int i = 0; i < q.items.size(); i++)
                    headers.add(headerFor(q.items.get(i)));
                outRows.add(agg);
            } else {
                if (!q.orderBy.isEmpty()) sortRows(rows);
                List<SelectItem> items = expandStars();
                if (q.distinct) rows = dedupe(rows, items);
                long from = q.offset;
                long to   = q.limit < 0 ? Long.MAX_VALUE : (from + q.limit);
                List<Row> sliced = new ArrayList<>();
                for (long i = from; i < rows.size() && i < to; i++) sliced.add(rows.get((int)i));
                rows = sliced;

                headers = new ArrayList<>();
                for (SelectItem it : items) headers.add(headerFor(it));
                outRows = new ArrayList<>();
                for (Row r : rows) {
                    List<Object> out = new ArrayList<>();
                    for (SelectItem it : items) out.add(it.expr.eval(r));
                    outRows.add(out);
                }
            }
            printTable(headers, outRows);
        }

        // ----- table loading -----
        private void loadTable(Source s) throws IOException {
            if (tables.containsKey(s.alias))
                throw new IllegalArgumentException("duplicate table alias: " + s.alias);
            TableMeta m = loadTableMeta(s.table);
            if (m == null) throw new IllegalArgumentException("table not found: " + s.table);
            tables.put(s.alias, m);
        }

        // ----- FROM + JOIN -----
        private List<Row> executeFromJoin() throws IOException {
            List<Row> rows = scanTable(q.from.alias, tables.get(q.from.alias), q.where, true);

            for (JoinClause j : q.joins) {
                TableMeta right = tables.get(j.source.alias);
                List<Row> result = new ArrayList<>();
                for (Row leftRow : rows) {
                    List<Row> matches = lookupJoinRows(j, leftRow, right);
                    if (matches.isEmpty()) {
                        if ("LEFT".equals(j.type)) {
                            Row combined = copyRow(leftRow);
                            addNulls(combined, j.source.alias, right);
                            result.add(combined);
                        }
                    } else {
                        for (Row rightRow : matches) {
                            Row combined = copyRow(leftRow);
                            mergeRow(combined, rightRow);
                            if (j.on == null || isTruthy(j.on.eval(combined)))
                                result.add(combined);
                        }
                    }
                }
                rows = result;
            }
            return rows;
        }

        private List<Row> lookupJoinRows(JoinClause j, Row leftRow, TableMeta right) throws IOException {
            if (j.on != null) {
                if (right.pkColumn != null) {
                    Object v = tryExtractJoinKey(j.on, j.source.alias, right.pkColumn, leftRow);
                    if (v != null) {
                        List<Long> offs = lookupByHash(right.pkHashFile, v);
                        if (offs != null) {
                            List<Row> out = new ArrayList<>();
                            for (long off : offs) {
                                Row r = readRowAt(right, off, j.source.alias);
                                if (equalValues(
                                        r.values.get(j.source.alias + "." + right.pkColumn.name), v))
                                    out.add(r);
                            }
                            return out;
                        }
                    }
                }
                for (ColumnMeta col : right.columns) {
                    if (!col.unique) continue;
                    Object v = tryExtractJoinKey(j.on, j.source.alias, col, leftRow);
                    if (v != null) {
                        Path file = right.uniquesDir.resolve(col.name + "_unique.hash");
                        List<Long> offs = lookupByHash(file, v);
                        if (offs != null) {
                            List<Row> out = new ArrayList<>();
                            for (long off : offs) {
                                Row r = readRowAt(right, off, j.source.alias);
                                if (equalValues(r.values.get(j.source.alias + "." + col.name), v))
                                    out.add(r);
                            }
                            return out;
                        }
                    }
                }
            }
            return scanTable(j.source.alias, right, null, false);
        }

        private Object tryExtractJoinKey(Expr e, String alias, ColumnMeta col, Row ctx) {
            if (!(e instanceof BinaryExpr)) return null;
            BinaryExpr be = (BinaryExpr) e;
            if (!"=".equals(be.op)) return null;
            Expr other = null;
            if (isColRef(be.left,  alias, col)) other = be.right;
            else if (isColRef(be.right, alias, col)) other = be.left;
            if (other == null) return null;
            try { return other.eval(ctx); }
            catch (RuntimeException ex) { return null; }
        }

        private boolean isColRef(Expr e, String alias, ColumnMeta col) {
            if (!(e instanceof ColumnRefExpr)) return false;
            ColumnRefExpr cr = (ColumnRefExpr) e;
            if (!cr.column.equalsIgnoreCase(col.name)) return false;
            return cr.alias == null || cr.alias.equals(alias);
        }

        // ----- single-table scan with index selection -----
        private List<Row> scanTable(String alias, TableMeta meta, Expr where, boolean allowWhereIndex)
                throws IOException {
            List<Row> rows = new ArrayList<>();

            if (allowWhereIndex && where != null) {
                for (Expr conjunct : flattenAnd(where)) {
                    if (meta.pkColumn != null) {
                        Object v = tryExtractEqObject(conjunct, alias, meta.pkColumn);
                        if (v != null) {
                            List<Long> offs = lookupByHash(meta.pkHashFile, v);
                            if (offs != null) {
                                for (long off : offs) {
                                    Row r = readRowAt(meta, off, alias);
                                    if (equalValues(r.values.get(alias + "." + meta.pkColumn.name), v))
                                        rows.add(r);
                                }
                                return rows;
                            }
                        }
                    }
                    for (ColumnMeta col : meta.columns) {
                        if (!col.unique) continue;
                        Object v = tryExtractEqObject(conjunct, alias, col);
                        if (v != null) {
                            Path f = meta.uniquesDir.resolve(col.name + "_unique.hash");
                            List<Long> offs = lookupByHash(f, v);
                            if (offs != null) {
                                for (long off : offs) {
                                    Row r = readRowAt(meta, off, alias);
                                    if (equalValues(r.values.get(alias + "." + col.name), v))
                                        rows.add(r);
                                }
                                return rows;
                            }
                        }
                    }
                }
            }

            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
                long n = raf.length() / meta.rowBytes;
                for (long i = 0; i < n; i++) {
                    rows.add(readRowAt(raf, i * meta.rowBytes, meta, alias));
                }
            }
            return rows;
        }

        private Object tryExtractEqObject(Expr e, String alias, ColumnMeta col) {
            if (!(e instanceof BinaryExpr)) return null;
            BinaryExpr be = (BinaryExpr) e;
            if (!"=".equals(be.op)) return null;
            if (be.left instanceof ColumnRefExpr && be.right instanceof LiteralExpr) {
                ColumnRefExpr cr = (ColumnRefExpr) be.left;
                if (cr.column.equalsIgnoreCase(col.name)
                        && (cr.alias == null || cr.alias.equals(alias)))
                    return ((LiteralExpr) be.right).value;
            }
            if (be.right instanceof ColumnRefExpr && be.left instanceof LiteralExpr) {
                ColumnRefExpr cr = (ColumnRefExpr) be.right;
                if (cr.column.equalsIgnoreCase(col.name)
                        && (cr.alias == null || cr.alias.equals(alias)))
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

        // ----- row read / merge -----
        private Row readRowAt(TableMeta meta, long offset, String alias) throws IOException {
            try (RandomAccessFile raf = new RandomAccessFile(meta.dataFile.toFile(), "r")) {
                return readRowAt(raf, offset, meta, alias);
            }
        }
        private Row readRowAt(RandomAccessFile raf, long offset, TableMeta meta, String alias)
                throws IOException {
            raf.seek(offset);
            Row row = new Row();
            row.presentAliases.add(alias);
            for (ColumnMeta col : meta.columns) {
                Object val = readField(raf, col);
                row.values.put(alias + "." + col.name, val);
            }
            return row;
        }
        private Object readField(RandomAccessFile raf, ColumnMeta col) throws IOException {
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
        private Row copyRow(Row src) {
            Row r = new Row();
            r.values.putAll(src.values);
            r.presentAliases.addAll(src.presentAliases);
            return r;
        }
        private void mergeRow(Row target, Row src) {
            target.values.putAll(src.values);
            target.presentAliases.addAll(src.presentAliases);
        }
        private void addNulls(Row target, String alias, TableMeta meta) {
            for (ColumnMeta col : meta.columns)
                target.values.put(alias + "." + col.name, null);
            target.presentAliases.add(alias);
        }

        // ----- ORDER BY -----
        private void sortRows(List<Row> rows) {
            rows.sort((a, b) -> {
                for (OrderByItem it : q.orderBy) {
                    Object va = it.expr.eval(a);
                    Object vb = it.expr.eval(b);
                    int cmp;
                    if (va == null && vb == null) cmp = 0;
                    else if (va == null) cmp = 1;
                    else if (vb == null) cmp = -1;
                    else cmp = compareValues(va, vb);
                    if (cmp != 0) return it.desc ? -cmp : cmp;
                }
                return 0;
            });
        }

        // ----- aggregation -----
        private List<Object> computeAggregates(List<Row> rows) {
            List<Object> out = new ArrayList<>();
            for (SelectItem it : q.items) {
                if (it.aggFn == null) {
                    out.add(rows.isEmpty() ? null : it.expr.eval(rows.get(0)));
                    continue;
                }
                switch (it.aggFn) {
                    case COUNT:
                        if (it.aggStar) out.add((long) rows.size());
                        else {
                            long c = 0;
                            for (Row r : rows) if (it.expr.eval(r) != null) c++;
                            out.add(c);
                        }
                        break;
                    case SUM: {
                        boolean anyLong = false, anyDouble = false;
                        long ls = 0; double ds = 0;
                        for (Row r : rows) {
                            Object v = it.expr.eval(r);
                            if (v == null) continue;
                            if (v instanceof Long)   { anyLong = true;   ls += (Long) v; }
                            else if (v instanceof Double) { anyDouble = true; ds += (Double) v; }
                            else throw new IllegalArgumentException("SUM over non-numeric");
                        }
                        if (anyDouble) out.add(ls + ds);
                        else if (anyLong) out.add(ls);
                        else out.add(null);
                        break;
                    }
                    case AVG: {
                        double s = 0; long n = 0;
                        for (Row r : rows) {
                            Object v = it.expr.eval(r);
                            if (v == null) continue;
                            if (!(v instanceof Number))
                                throw new IllegalArgumentException("AVG over non-numeric");
                            s += ((Number) v).doubleValue();
                            n++;
                        }
                        out.add(n == 0 ? null : s / n);
                        break;
                    }
                    case MIN: {
                        Object m = null;
                        for (Row r : rows) {
                            Object v = it.expr.eval(r);
                            if (v == null) continue;
                            if (m == null || compareValues(v, m) < 0) m = v;
                        }
                        out.add(m);
                        break;
                    }
                    case MAX: {
                        Object m = null;
                        for (Row r : rows) {
                            Object v = it.expr.eval(r);
                            if (v == null) continue;
                            if (m == null || compareValues(v, m) > 0) m = v;
                        }
                        out.add(m);
                        break;
                    }
                }
            }
            return out;
        }

        private List<Row> dedupe(List<Row> rows, List<SelectItem> items) {
            List<Row> out = new ArrayList<>();
            Set<List<Object>> seen = new HashSet<>();
            for (Row r : rows) {
                List<Object> key = new ArrayList<>();
                for (SelectItem it : items) key.add(it.expr.eval(r));
                if (seen.add(key)) out.add(r);
            }
            return out;
        }

        private List<SelectItem> expandStars() {
            List<SelectItem> out = new ArrayList<>();
            for (SelectItem it : q.items) {
                if (!it.star) { out.add(it); continue; }
                if (it.starTable != null) {
                    TableMeta m = tables.get(it.starTable);
                    if (m == null)
                        throw new IllegalArgumentException("unknown table: " + it.starTable);
                    for (ColumnMeta c : m.columns) out.add(colItem(it.starTable, c));
                } else {
                    for (Map.Entry<String, TableMeta> e : tables.entrySet())
                        for (ColumnMeta c : e.getValue().columns)
                            out.add(colItem(e.getKey(), c));
                }
            }
            return out;
        }
        private SelectItem colItem(String alias, ColumnMeta c) {
            SelectItem si = new SelectItem();
            si.expr = new ColumnRefExpr(alias, c.name);
            si.alias = c.name;
            return si;
        }
        private String headerFor(SelectItem it) {
            if (it.alias != null) return it.alias;
            if (it.aggFn != null) return it.aggFn.name() + "(" + (it.aggStar ? "*" : "...") + ")";
            if (it.expr instanceof ColumnRefExpr) return ((ColumnRefExpr) it.expr).column;
            return "expr";
        }

        // ----- hash file lookup (same format as InsertInstruction) -----
        @SuppressWarnings("unchecked")
        private List<Long> lookupByHash(Path file, Object key) {
            if (file == null || !Files.exists(file)) return null;
            try {
                if (Files.size(file) == 0) return null;
                try (ObjectInputStream in = new ObjectInputStream(
                        new BufferedInputStream(Files.newInputStream(file)))) {
                    Object o = in.readObject();
                    if (!(o instanceof Map)) return null;
                    Map<Long, List<Long>> map = (Map<Long, List<Long>>) o;
                    return map.get(hashOf(normalizeForHash(key)));
                }
            } catch (IOException | ClassNotFoundException e) {
                return null;
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /*  Value helpers                                                      */
    /* ------------------------------------------------------------------ */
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
            return java.math.BigDecimal.valueOf(d).stripTrailingZeros().toPlainString();
        }
        return v.toString();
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
        if (a instanceof Number && b instanceof Number) {
            double da = ((Number) a).doubleValue(), db = ((Number) b).doubleValue();
            int c = Double.compare(da, db);
            return c != 0 ? c : 0; // avoid -0.0 vs 0.0 shenanigans
        }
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

    /* ------------------------------------------------------------------ */
    /*  Table meta loader                                                  */
    /* ------------------------------------------------------------------ */
    private static TableMeta loadTableMeta(String tableName) throws IOException {
        TableMeta m = new TableMeta();
        m.name = tableName;
        m.dir = Paths.get("tablesFolder", tableName);
        Path props = m.dir.resolve(tableName + "_properties.txt");
        m.dataFile = m.dir.resolve(tableName + "_data.txt");
        Path indexesDir = m.dir.resolve("indexes");
        m.uniquesDir = m.dir.resolve("uniques");
        m.pkHashFile = indexesDir.resolve(tableName + "_primaryKey.hash");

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
                for (String p : props2.split(",")) {
                    String prop = p.trim().toLowerCase(Locale.ROOT);
                    if (prop.equals("not null")) c.notNull = true;
                    else if (prop.equals("unique")) c.unique = true;
                    else if (prop.equals("auto increment")) c.autoIncrement = true;
                    else if (prop.equals("primary key")) c.primaryKey = true;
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

    /* ------------------------------------------------------------------ */
    /*  Output                                                             */
    /* ------------------------------------------------------------------ */
    private static void printTable(List<String> headers, List<List<Object>> rows) {
        if (headers.isEmpty()) return;
        int[] w = new int[headers.size()];
        for (int i = 0; i < headers.size(); i++) w[i] = headers.get(i).length();
        for (List<Object> r : rows)
            for (int i = 0; i < r.size(); i++) {
                String s = r.get(i) == null ? "NULL" : r.get(i).toString();
                w[i] = Math.max(w[i], s.length());
            }
        StringBuilder sep = new StringBuilder("+");
        for (int x : w) sep.append("-".repeat(x + 2)).append('+');
        System.out.println(sep);
        System.out.print('|');
        for (int i = 0; i < headers.size(); i++)
            System.out.print(" " + pad(headers.get(i), w[i]) + " |");
        System.out.println();
        System.out.println(sep);
        for (List<Object> r : rows) {
            System.out.print('|');
            for (int i = 0; i < r.size(); i++) {
                String s = r.get(i) == null ? "NULL" : r.get(i).toString();
                System.out.print(" " + pad(s, w[i]) + " |");
            }
            System.out.println();
        }
        System.out.println(sep);
        System.out.println(rows.size() + " row(s)");
    }
    private static String pad(String s, int n) {
        return s.length() >= n ? s : s + " ".repeat(n - s.length());
    }

    /* ------------------------------------------------------------------ */
    /*  Public entry point                                                 */
    /* ------------------------------------------------------------------ */
    public static boolean selectInstructionFamily(String commandInp) {
        if (commandInp == null || commandInp.trim().isEmpty()) return false;
        try {
            SelectQuery q = new Parser(commandInp).parse();
            if (q == null) return false;
            new Executor(q).execute();
            return true;
        } catch (IllegalArgumentException e) {
            System.out.println("select syntax error: " + e.getMessage());
            return true;
        } catch (IOException e) {
            System.out.println("select io error: " + e.getMessage());
            return true;
        } catch (Exception e) {
            System.out.println("select error: " + e);
            return true;
        }
    }
}