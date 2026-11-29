package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * First-stage SQL compiler for JaliDB.
 *
 * Converts supported SQL statements into JaliInstruction objects.
 * Uses InstructionParameterEncoder to separate parameter data
 * from SQL syntax.
 */
public final class InstructionCompiler {

    private final InstructionParameterEncoder parameterEncoder =
            new InstructionParameterEncoder();

    private static final Pattern DATABASE_PATTERN =
            Pattern.compile(
                    "^(CREATE|DROP)\\s+DATABASE\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\b",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern TABLE_PATTERN =
            Pattern.compile(
                    "^(CREATE|DROP)\\s+TABLE\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\b",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern TRUNCATE_PATTERN =
            Pattern.compile(
                    "^TRUNCATE\\s+TABLE\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\b",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern ALTER_PATTERN =
            Pattern.compile(
                    "^ALTER\\s+TABLE\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\s+(ADD|DROP)\\s+COLUMN\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\b",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern INSERT_PATTERN =
            Pattern.compile(
                    "^INSERT\\s+INTO\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\b",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern UPDATE_PATTERN =
            Pattern.compile(
                    "^UPDATE\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\s+SET\\b",
                    Pattern.CASE_INSENSITIVE
            );

    private static final Pattern SELECT_PATTERN =
            Pattern.compile(
                    "^SELECT\\s+.+?\\s+FROM\\s+([a-zA-Z_][a-zA-Z0-9_$]*)\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.DOTALL
            );


    /**
     * Compiles an SQL statement without parameters.
     */
    public JaliInstruction compile(String sql) {

        return compile(sql, new ArrayList<String>());
    }


    /**
     * Compiles an SQL statement with parameter values.
     */
    public JaliInstruction compile(
            String sql,
            String... parameters
    ) {

        List<String> parameterList = new ArrayList<>();

        if (parameters != null) {
            for (String parameter : parameters) {
                parameterList.add(parameter);
            }
        }

        return compile(sql, parameterList);
    }


    /**
     * Compiles an SQL statement using a parameter list.
     *
     * Parameter values are never inserted directly into SQL.
     */
    public JaliInstruction compile(
            String sql,
            List<String> parameters
    ) {

        if (sql == null || sql.trim().isEmpty()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be null or empty."
            );
        }

        List<String> safeParameters =
                parameters == null
                        ? new ArrayList<String>()
                        : new ArrayList<>(parameters);

        /*
         * Normalize the original SQL.
         */
        String normalizedSql = normalizeStatement(sql);

        /*
         * Encode placeholders before creating the instruction.
         *
         * The encoded SQL contains internal markers such as:
         * enc(#1), enc(#2)
         *
         * Actual values remain in a separate parameter list.
         */
        InstructionParameterEncoder.EncodedQuery encodedQuery =
                parameterEncoder.encode(
                        normalizedSql,
                        safeParameters
                );

        return createInstruction(
                encodedQuery.getEncodedSql(),
                encodedQuery.getParameters()
        );
    }


    /**
     * Identifies the SQL operation and creates its instruction.
     */
    private JaliInstruction createInstruction(
            String encodedSql,
            List<String> parameters
    ) {

        JaliInstruction.Operation operation;

        String databaseName = null;
        String tableName = null;

        Map<String, String> arguments =
                new LinkedHashMap<>();

        /*
         * CREATE DATABASE / DROP DATABASE
         */
        Matcher matcher =
                DATABASE_PATTERN.matcher(encodedSql);

        if (matcher.find()) {

            String command =
                    matcher.group(1).toUpperCase();

            databaseName = matcher.group(2);

            operation = command.equals("CREATE")
                    ? JaliInstruction.Operation.CREATE_DATABASE
                    : JaliInstruction.Operation.DROP_DATABASE;
        }

        /*
         * TRUNCATE TABLE
         */
        else if ((matcher = TRUNCATE_PATTERN.matcher(encodedSql)).find()) {

            operation =
                    JaliInstruction.Operation.TRUNCATE_TABLE;

            tableName = matcher.group(1);
        }

        /*
         * ALTER TABLE ADD COLUMN / DROP COLUMN
         */
        else if ((matcher = ALTER_PATTERN.matcher(encodedSql)).find()) {

            tableName = matcher.group(1);

            String action =
                    matcher.group(2).toUpperCase();

            String columnName = matcher.group(3);

            operation = action.equals("ADD")
                    ? JaliInstruction.Operation.ALTER_ADD_COLUMN
                    : JaliInstruction.Operation.ALTER_DROP_COLUMN;

            arguments.put("columnName", columnName);
        }

        /*
         * CREATE TABLE / DROP TABLE
         */
        else if ((matcher = TABLE_PATTERN.matcher(encodedSql)).find()) {

            String command =
                    matcher.group(1).toUpperCase();

            tableName = matcher.group(2);

            operation = command.equals("CREATE")
                    ? JaliInstruction.Operation.CREATE_TABLE
                    : JaliInstruction.Operation.DROP_TABLE;
        }

        /*
         * INSERT INTO
         */
        else if ((matcher = INSERT_PATTERN.matcher(encodedSql)).find()) {

            operation = JaliInstruction.Operation.INSERT;

            tableName = matcher.group(1);
        }

        /*
         * UPDATE
         */
        else if ((matcher = UPDATE_PATTERN.matcher(encodedSql)).find()) {

            operation = JaliInstruction.Operation.UPDATE;

            tableName = matcher.group(1);
        }

        /*
         * SELECT
         */
        else if ((matcher = SELECT_PATTERN.matcher(encodedSql)).find()) {

            operation = JaliInstruction.Operation.SELECT;

            tableName = matcher.group(1);
        }

        else {

            throw new IllegalArgumentException(
                    "Unsupported or invalid SQL statement."
            );
        }

        /*
         * Store encoded SQL.
         *
         * Do not store parameter values inside this string.
         */
        arguments.put("encodedSql", encodedSql);

        return new JaliInstruction(
                operation,
                databaseName,
                tableName,
                arguments,
                parameters
        );
    }


    /**
     * Removes surrounding whitespace and one optional
     * trailing semicolon.
     *
     * Rejects multiple SQL statements.
     */
    private String normalizeStatement(String sql) {

        StringBuilder result = new StringBuilder();

        boolean insideString = false;

        for (int i = 0; i < sql.length(); i++) {

            char current = sql.charAt(i);

            if (current == '`') {

                result.append(current);

                /*
                 * Doubled backticks represent an escaped
                 * backtick inside a string.
                 */
                if (insideString
                        && i + 1 < sql.length()
                        && sql.charAt(i + 1) == '`') {

                    result.append('`');
                    i++;
                    continue;
                }

                insideString = !insideString;
                continue;
            }

            if (current == ';' && !insideString) {

                /*
                 * Only whitespace may follow the terminator.
                 */
                for (int j = i + 1; j < sql.length(); j++) {

                    if (!Character.isWhitespace(sql.charAt(j))) {

                        throw new IllegalArgumentException(
                                "Multiple SQL statements are not allowed."
                        );
                    }
                }

                break;
            }

            result.append(current);
        }

        if (insideString) {
            throw new IllegalArgumentException(
                    "SQL contains an unterminated backtick string."
            );
        }

        String normalized = result.toString().trim();

        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        return normalized;
    }
}