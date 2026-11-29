package jaliwebengine.JaliDB.Instructions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses SQL conditions into an Abstract Syntax Tree (AST).
 *
 * Supported:
 * - Comparison operators
 * - AND / OR
 * - Parentheses
 * - Column references
 * - String, numeric, Boolean and NULL literals
 * - Encoded parameter references
 *
 * AND has higher precedence than OR.
 */
public final class SqlExpressionParser {

    private static final Pattern NUMBER_PATTERN =
            Pattern.compile(
                    "-?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?"
            );

    private static final int MAX_NESTING_DEPTH = 256;


    // ---------------------------------------------------------
    // PUBLIC EXPRESSION TYPES
    // ---------------------------------------------------------

    public interface Expression {
    }


    public enum LogicalOperator {
        AND,
        OR
    }


    public enum ComparisonOperator {
        EQUAL,
        NOT_EQUAL,
        LESS_THAN,
        GREATER_THAN,
        LESS_THAN_OR_EQUAL,
        GREATER_THAN_OR_EQUAL
    }


    public enum OperandType {
        COLUMN,
        STRING,
        NUMBER,
        BOOLEAN,
        NULL,
        PARAMETER
    }


    public static final class LogicalExpression
            implements Expression {

        private final LogicalOperator operator;
        private final Expression left;
        private final Expression right;

        private LogicalExpression(
                LogicalOperator operator,
                Expression left,
                Expression right
        ) {
            this.operator = operator;
            this.left = left;
            this.right = right;
        }

        public LogicalOperator getOperator() {
            return operator;
        }

        public Expression getLeft() {
            return left;
        }

        public Expression getRight() {
            return right;
        }
    }


    public static final class ComparisonExpression
            implements Expression {

        private final Operand left;
        private final ComparisonOperator operator;
        private final Operand right;

        private ComparisonExpression(
                Operand left,
                ComparisonOperator operator,
                Operand right
        ) {
            this.left = left;
            this.operator = operator;
            this.right = right;
        }

        public Operand getLeft() {
            return left;
        }

        public ComparisonOperator getOperator() {
            return operator;
        }

        public Operand getRight() {
            return right;
        }
    }


    public static final class Operand {

        private final OperandType type;
        private final String value;

        private Operand(
                OperandType type,
                String value
        ) {
            this.type = type;
            this.value = value;
        }

        public OperandType getType() {
            return type;
        }

        public String getValue() {
            return value;
        }
    }


    // ---------------------------------------------------------
    // TOKEN TYPES
    // ---------------------------------------------------------

    private enum TokenType {

        IDENTIFIER,
        STRING,
        NUMBER,
        PARAMETER,
        BOOLEAN,
        NULL,

        AND,
        OR,

        OPERATOR,

        LEFT_PAREN,
        RIGHT_PAREN
    }


    private static final class Token {

        private final TokenType type;
        private final String value;

        private Token(
                TokenType type,
                String value
        ) {
            this.type = type;
            this.value = value;
        }
    }


    // ---------------------------------------------------------
    // PARSER STATE
    // ---------------------------------------------------------

    /*
     * These fields are protected by synchronization on parse().
     * A shared parser instance can therefore safely be used
     * by multiple worker threads.
     */

    private List<Token> tokens;
    private int position;
    private int nestingDepth;


    // ---------------------------------------------------------
    // PUBLIC API
    // ---------------------------------------------------------

    /**
     * Parses a SQL condition and returns its expression tree.
     *
     * Example:
     *
     * age > 18 AND (status = `active` OR verified = TRUE)
     *
     * Synchronized because parser state is instance-specific.
     */
    public synchronized Expression parse(String expression) {

        if (expression == null || expression.trim().isEmpty()) {
            throw new IllegalArgumentException(
                    "Expression cannot be null or empty."
            );
        }

        tokens = tokenize(expression);
        position = 0;
        nestingDepth = 0;

        Expression result = parseOrExpression();

        if (position < tokens.size()) {
            throw syntaxError(
                    "Unexpected token: " + peek().value
            );
        }

        return result;
    }


    // ---------------------------------------------------------
    // GRAMMAR
    // ---------------------------------------------------------

    /**
     * OR has the lowest logical precedence.
     */
    private Expression parseOrExpression() {

        Expression left = parseAndExpression();

        while (match(TokenType.OR)) {

            Expression right = parseAndExpression();

            left = new LogicalExpression(
                    LogicalOperator.OR,
                    left,
                    right
            );
        }

        return left;
    }


    /**
     * AND has higher precedence than OR.
     */
    private Expression parseAndExpression() {

        Expression left = parsePrimaryExpression();

        while (match(TokenType.AND)) {

            Expression right = parsePrimaryExpression();

            left = new LogicalExpression(
                    LogicalOperator.AND,
                    left,
                    right
            );
        }

        return left;
    }


    /**
     * Handles parenthesized expressions and comparisons.
     */
    private Expression parsePrimaryExpression() {

        if (match(TokenType.LEFT_PAREN)) {

            nestingDepth++;

            if (nestingDepth > MAX_NESTING_DEPTH) {
                throw syntaxError(
                        "Maximum expression nesting depth exceeded."
                );
            }

            try {

                Expression expression = parseOrExpression();

                consume(
                        TokenType.RIGHT_PAREN,
                        "Expected closing parenthesis."
                );

                return expression;

            } finally {

                nestingDepth--;
            }
        }

        return parseComparison();
    }


    /**
     * Parses:
     *
     * operand operator operand
     */
    private Expression parseComparison() {

        Operand left = parseOperand();

        Token operatorToken = consume(
                TokenType.OPERATOR,
                "Expected a comparison operator."
        );

        ComparisonOperator operator =
                convertOperator(operatorToken.value);

        Operand right = parseOperand();

        return new ComparisonExpression(
                left,
                operator,
                right
        );
    }


    /**
     * Parses a column reference, literal or parameter.
     */
    private Operand parseOperand() {

        if (position >= tokens.size()) {
            throw syntaxError(
                    "Expected an expression operand."
            );
        }

        Token token = advance();

        switch (token.type) {

            case IDENTIFIER:
                return new Operand(
                        OperandType.COLUMN,
                        token.value
                );

            case STRING:
                return new Operand(
                        OperandType.STRING,
                        token.value
                );

            case NUMBER:
                return new Operand(
                        OperandType.NUMBER,
                        token.value
                );

            case BOOLEAN:
                return new Operand(
                        OperandType.BOOLEAN,
                        token.value
                );

            case NULL:
                return new Operand(
                        OperandType.NULL,
                        null
                );

            case PARAMETER:
                return new Operand(
                        OperandType.PARAMETER,
                        token.value
                );

            default:
                throw syntaxError(
                        "Invalid operand: " + token.value
                );
        }
    }


    // ---------------------------------------------------------
    // TOKENIZER
    // ---------------------------------------------------------

    private List<Token> tokenize(String expression) {

        List<Token> result = new ArrayList<>();

        int index = 0;

        while (index < expression.length()) {

            char current = expression.charAt(index);

            if (Character.isWhitespace(current)) {
                index++;
                continue;
            }


            // Backtick-delimited strings.

            if (current == '`') {

                StringBuilder value = new StringBuilder();

                index++;

                boolean closed = false;

                while (index < expression.length()) {

                    char character = expression.charAt(index);

                    if (character == '`') {

                        if (index + 1 < expression.length()
                                && expression.charAt(index + 1) == '`') {

                            value.append('`');
                            index += 2;
                            continue;
                        }

                        closed = true;
                        index++;
                        break;
                    }

                    value.append(character);
                    index++;
                }

                if (!closed) {
                    throw syntaxError(
                            "Unterminated string literal."
                    );
                }

                result.add(
                        new Token(
                                TokenType.STRING,
                                value.toString()
                        )
                );

                continue;
            }


            // Parentheses.

            if (current == '(') {

                result.add(
                        new Token(
                                TokenType.LEFT_PAREN,
                                "("
                        )
                );

                index++;
                continue;
            }

            if (current == ')') {

                result.add(
                        new Token(
                                TokenType.RIGHT_PAREN,
                                ")"
                        )
                );

                index++;
                continue;
            }


            // Comparison operators.

            if (isOperatorStart(current)) {

                String operator;

                if (index + 1 < expression.length()
                        && isTwoCharacterOperator(
                                expression.substring(index, index + 2)
                        )) {

                    operator = expression.substring(
                            index,
                            index + 2
                    );

                    index += 2;

                } else {

                    operator = String.valueOf(current);
                    index++;
                }

                result.add(
                        new Token(
                                TokenType.OPERATOR,
                                operator
                        )
                );

                continue;
            }


            // Encoded parameter references: enc(#1).

            if (startsWithParameterMarker(expression, index)) {

                index += 4;

                while (index < expression.length()
                        && Character.isWhitespace(
                                expression.charAt(index)
                        )) {
                    index++;
                }

                if (index >= expression.length()
                        || expression.charAt(index) != '#') {

                    throw syntaxError(
                            "Invalid parameter marker."
                    );
                }

                index++;

                int numberStart = index;

                while (index < expression.length()
                        && Character.isDigit(
                                expression.charAt(index)
                        )) {
                    index++;
                }

                if (numberStart == index) {
                    throw syntaxError(
                            "Parameter marker requires an index."
                    );
                }

                String parameterNumber =
                        expression.substring(numberStart, index);

                while (index < expression.length()
                        && Character.isWhitespace(
                                expression.charAt(index)
                        )) {
                    index++;
                }

                if (index >= expression.length()
                        || expression.charAt(index) != ')') {

                    throw syntaxError(
                            "Invalid parameter marker closing parenthesis."
                    );
                }

                index++;

                int parameterIndex;

                try {

                    parameterIndex =
                            Integer.parseInt(parameterNumber);

                } catch (NumberFormatException exception) {

                    throw syntaxError(
                            "Parameter index is too large."
                    );
                }

                if (parameterIndex <= 0) {
                    throw syntaxError(
                            "Parameter indexes start at 1."
                    );
                }

                result.add(
                        new Token(
                                TokenType.PARAMETER,
                                String.valueOf(parameterIndex)
                        )
                );

                continue;
            }


            // Numeric literals.

            Matcher numberMatcher =
                    NUMBER_PATTERN.matcher(expression);

            numberMatcher.region(index, expression.length());

            if (numberMatcher.lookingAt()) {

                String number = numberMatcher.group();

                result.add(
                        new Token(
                                TokenType.NUMBER,
                                number
                        )
                );

                index += number.length();
                continue;
            }


            // Identifiers and logical keywords.

            if (isIdentifierStart(current)) {

                int start = index;

                while (index < expression.length()
                        && isIdentifierPart(
                                expression.charAt(index)
                        )) {
                    index++;
                }

                String word =
                        expression.substring(start, index);

                String normalized =
                        word.toUpperCase(Locale.ROOT);

                switch (normalized) {

                    case "AND":
                        result.add(
                                new Token(TokenType.AND, word)
                        );
                        break;

                    case "OR":
                        result.add(
                                new Token(TokenType.OR, word)
                        );
                        break;

                    case "TRUE":
                    case "FALSE":
                        result.add(
                                new Token(TokenType.BOOLEAN, normalized)
                        );
                        break;

                    case "NULL":
                        result.add(
                                new Token(TokenType.NULL, normalized)
                        );
                        break;

                    default:
                        result.add(
                                new Token(TokenType.IDENTIFIER, word)
                        );
                        break;
                }

                continue;
            }


            throw syntaxError(
                    "Unexpected character: " + current
            );
        }

        return Collections.unmodifiableList(result);
    }


    // ---------------------------------------------------------
    // TOKEN HELPERS
    // ---------------------------------------------------------

    private boolean startsWithParameterMarker(
            String expression,
            int index
    ) {

        return index + 4 <= expression.length()
                && expression.regionMatches(
                        true,
                        index,
                        "enc(",
                        0,
                        4
                );
    }


    private boolean isOperatorStart(char character) {

        return character == '='
                || character == '!'
                || character == '<'
                || character == '>';
    }


    private boolean isTwoCharacterOperator(String operator) {

        return operator.equals("!=")
                || operator.equals("<>")
                || operator.equals("<=")
                || operator.equals(">=");
    }


    private boolean isIdentifierStart(char character) {

        return Character.isLetter(character)
                || character == '_';
    }


    private boolean isIdentifierPart(char character) {

        return Character.isLetterOrDigit(character)
                || character == '_'
                || character == '$'
                || character == '.';
    }


    private ComparisonOperator convertOperator(String operator) {

        switch (operator) {

            case "=":
                return ComparisonOperator.EQUAL;

            case "!=":
            case "<>":
                return ComparisonOperator.NOT_EQUAL;

            case "<":
                return ComparisonOperator.LESS_THAN;

            case ">":
                return ComparisonOperator.GREATER_THAN;

            case "<=":
                return ComparisonOperator.LESS_THAN_OR_EQUAL;

            case ">=":
                return ComparisonOperator.GREATER_THAN_OR_EQUAL;

            default:
                throw syntaxError(
                        "Unsupported comparison operator: " + operator
                );
        }
    }


    // ---------------------------------------------------------
    // PARSER HELPERS
    // ---------------------------------------------------------

    private boolean match(TokenType type) {

        if (position >= tokens.size()) {
            return false;
        }

        if (tokens.get(position).type != type) {
            return false;
        }

        position++;
        return true;
    }


    private Token consume(
            TokenType type,
            String errorMessage
    ) {

        if (position >= tokens.size()
                || tokens.get(position).type != type) {

            throw syntaxError(errorMessage);
        }

        return advance();
    }


    private Token advance() {
        return tokens.get(position++);
    }


    private Token peek() {
        return tokens.get(position);
    }


    private IllegalArgumentException syntaxError(String message) {

        return new IllegalArgumentException(
                "SQL expression error: " + message
        );
    }
}