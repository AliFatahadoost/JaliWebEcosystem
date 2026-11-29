package jaliwebengine.JaliUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class wordParser {

    private final String text;
    private final List<String> tokens;

    private int cursor = 0;

    private String selectedWord = "";


    public wordParser(String text) {

        if (text == null) {
            throw new IllegalArgumentException(
                    "Parser input cannot be null."
            );
        }

        this.text = text;
        this.tokens = tokenize(text);
    }


    /*
     * Returns the currently selected token.
     */
    public String getCurrentWord() {
        return selectedWord;
    }


    /*
     * Returns the next token.
     *
     * Returns an empty string when there are no more tokens.
     */
    public String goToNextWord() {

        if (!hasNext()) {
            selectedWord = "";
            return "";
        }

        selectedWord = tokens.get(cursor);

        cursor++;

        return selectedWord;
    }


    /*
     * Returns the previous token.
     *
     * Moving backwards also updates the cursor.
     */
    public String goToPastWord() {

        if (!hasPrevious()) {
            selectedWord = "";
            return "";
        }

        cursor--;

        selectedWord = tokens.get(cursor);

        return selectedWord;
    }


    /*
     * Checks whether another token exists.
     */
    public boolean hasNext() {
        return cursor < tokens.size();
    }


    /*
     * Checks whether a previous token exists.
     */
    public boolean hasPrevious() {
        return cursor > 0;
    }


    /*
     * Returns the current token position.
     */
    public int getCursorPosition() {
        return cursor;
    }


    /*
     * Returns the total number of tokens.
     */
    public int getTokenCount() {
        return tokens.size();
    }


    /*
     * Returns an unmodifiable view of all tokens.
     */
    public List<String> getTokens() {
        return Collections.unmodifiableList(tokens);
    }


    /*
     * Resets navigation to the beginning.
     */
    public void reset() {

        cursor = 0;
        selectedWord = "";
    }


    /*
     * Tokenizes SQL input.
     *
     * Backtick-delimited strings remain a single token.
     * Multi-character comparison operators remain together.
     */
    private List<String> tokenize(String input) {

        ArrayList<String> result = new ArrayList<>();

        StringBuilder token = new StringBuilder();

        int i = 0;

        while (i < input.length()) {

            char current = input.charAt(i);


            // Ignore whitespace.

            if (Character.isWhitespace(current)) {

                addToken(result, token);

                i++;

                continue;
            }


            // Handle backtick-delimited strings.

            if (current == '`') {

                addToken(result, token);

                StringBuilder quoted = new StringBuilder();

                quoted.append(current);

                i++;

                boolean closed = false;

                while (i < input.length()) {

                    char next = input.charAt(i);

                    quoted.append(next);

                    i++;

                    if (next == '`') {

                        // Two consecutive backticks represent
                        // an escaped backtick inside a string.

                        if (i < input.length()
                                && input.charAt(i) == '`') {

                            quoted.append('`');

                            i++;

                        } else {

                            closed = true;

                            break;
                        }
                    }
                }

                if (!closed) {

                    throw new IllegalArgumentException(
                            "Unclosed backtick string."
                    );
                }

                result.add(quoted.toString());

                continue;
            }


            // Handle punctuation.

            if (isPunctuation(current)) {

                addToken(result, token);

                result.add(String.valueOf(current));

                i++;

                continue;
            }


            // Handle SQL operators.

            if (isOperator(current)) {

                addToken(result, token);

                String operator = String.valueOf(current);

                if (i + 1 < input.length()) {

                    char next = input.charAt(i + 1);

                    if (isCombinedOperator(current, next)) {

                        operator += next;

                        i++;
                    }
                }

                result.add(operator);

                i++;

                continue;
            }


            // Ordinary characters belong to the current token.

            token.append(current);

            i++;
        }


        // Add the final token.

        addToken(result, token);

        return result;
    }


    /*
     * Adds a token if the builder contains something.
     */
    private void addToken(
            List<String> result,
            StringBuilder token
    ) {

        if (token.length() > 0) {

            result.add(token.toString());

            token.setLength(0);
        }
    }


    /*
     * SQL punctuation characters.
     */
    private boolean isPunctuation(char character) {

        return character == ','
                || character == '('
                || character == ')'
                || character == '['
                || character == ']'
                || character == '{'
                || character == '}'
                || character == ';';
    }


    /*
     * SQL operator characters.
     */
    private boolean isOperator(char character) {

        return character == '='
                || character == '<'
                || character == '>'
                || character == '!'
                || character == '+'
                || character == '-'
                || character == '*'
                || character == '/'
                || character == '%';
    }


    /*
     * Recognizes multi-character operators.
     */
    private boolean isCombinedOperator(
            char first,
            char second
    ) {

        return (first == '<' && second == '=')
                || (first == '>' && second == '=')
                || (first == '!' && second == '=')
                || (first == '<' && second == '>')
                || (first == '<' && second == '<')
                || (first == '>' && second == '>');
    }
}