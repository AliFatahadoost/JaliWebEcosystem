package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Encodes SQL parameter placeholders without inserting user values
 * directly into SQL text.
 *
 * Example:
 *
 * SELECT * FROM users WHERE name = ? AND age > ?
 *
 * Becomes:
 *
 * SELECT * FROM users WHERE name = enc(#1) AND age > enc(#2)
 *
 * Actual parameter values remain in a separate list.
 */
public final class InstructionParameterEncoder {

    private static final Pattern RESERVED_MARKER =
            Pattern.compile(
                    "(?i)enc\\s*\\(\\s*#\\d+\\s*\\)"
            );


    /**
     * Encodes an SQL statement without parameters.
     */
    public EncodedQuery encode(String sql) {
        return encode(sql, Collections.<String>emptyList());
    }


    /**
     * Encodes an SQL statement and keeps parameter values separate.
     */
    public EncodedQuery encode(
            String sql,
            List<String> parameters
    ) {

        Objects.requireNonNull(sql, "SQL cannot be null.");

        if (sql.trim().isEmpty()) {
            throw new IllegalArgumentException(
                    "SQL cannot be empty."
            );
        }

        List<String> safeParameters =
                parameters == null
                        ? Collections.<String>emptyList()
                        : new ArrayList<>(parameters);

        StringBuilder encodedSql = new StringBuilder();

        boolean insideString = false;
        int parameterIndex = 0;

        for (int i = 0; i < sql.length(); i++) {

            char current = sql.charAt(i);

            /*
             * Handle backtick-delimited strings.
             */
            if (current == '`') {

                encodedSql.append(current);

                /*
                 * Doubled backticks represent an escaped
                 * backtick inside a string.
                 */
                if (insideString
                        && i + 1 < sql.length()
                        && sql.charAt(i + 1) == '`') {

                    encodedSql.append('`');
                    i++;
                    continue;
                }

                insideString = !insideString;
                continue;
            }

            /*
             * Characters inside strings are never interpreted
             * as parameter placeholders or internal markers.
             */
            if (insideString) {
                encodedSql.append(current);
                continue;
            }

            /*
             * Prevent callers from injecting internal markers.
             */
            if (startsWithReservedMarker(sql, i)) {

                throw new IllegalArgumentException(
                        "SQL cannot contain reserved internal "
                                + "parameter markers."
                );
            }

            /*
             * Replace each unquoted question mark.
             */
            if (current == '?') {

                parameterIndex++;

                if (parameterIndex > safeParameters.size()) {

                    throw new IllegalArgumentException(
                            "Not enough parameter values. "
                                    + "Expected at least "
                                    + parameterIndex
                                    + "."
                    );
                }

                encodedSql.append("enc(#")
                        .append(parameterIndex)
                        .append(")");

                continue;
            }

            encodedSql.append(current);
        }

        if (insideString) {
            throw new IllegalArgumentException(
                    "SQL contains an unterminated backtick string."
            );
        }

        if (parameterIndex != safeParameters.size()) {

            throw new IllegalArgumentException(
                    "Parameter count mismatch. SQL contains "
                            + parameterIndex
                            + " placeholders but received "
                            + safeParameters.size()
                            + " parameter values."
            );
        }

        return new EncodedQuery(
                encodedSql.toString(),
                safeParameters
        );
    }


    /**
     * Checks whether an internal parameter marker begins
     * at the supplied SQL position.
     */
    private boolean startsWithReservedMarker(
            String sql,
            int position
    ) {

        if (!sql.regionMatches(
                true,
                position,
                "enc(",
                0,
                4
        )) {
            return false;
        }

        Matcher matcher =
                RESERVED_MARKER.matcher(sql);

        matcher.region(position, sql.length());

        return matcher.lookingAt();
    }


    /**
     * Immutable result containing encoded SQL and parameter values.
     */
    public static final class EncodedQuery {

        private final String encodedSql;
        private final List<String> parameters;


        private EncodedQuery(
                String encodedSql,
                List<String> parameters
        ) {

            this.encodedSql = encodedSql;

            this.parameters =
                    Collections.unmodifiableList(
                            new ArrayList<>(parameters)
                    );
        }


        public String getEncodedSql() {
            return encodedSql;
        }


        public List<String> getParameters() {
            return parameters;
        }


        public int getParameterCount() {
            return parameters.size();
        }


        /**
         * Retrieves a parameter using a one-based index.
         */
        public String getParameter(int index) {

            if (index < 1 || index > parameters.size()) {

                throw new IndexOutOfBoundsException(
                        "Invalid parameter index: " + index
                );
            }

            return parameters.get(index - 1);
        }
    }
}