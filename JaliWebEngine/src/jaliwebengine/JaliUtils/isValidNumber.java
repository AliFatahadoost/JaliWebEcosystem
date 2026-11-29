package jaliwebengine.JaliUtils;

import java.math.BigDecimal;
import java.math.BigInteger;

public final class isValidNumber {

    private isValidNumber() {
        // Utility class. No instances needed.
    }

    /*
     * Checks whether a string represents a valid integer.
     *
     * Examples:
     * 123       -> true
     * -123      -> true
     * +123      -> true
     * 12.5      -> false
     * 123abc    -> false
     */
    public static boolean IsStringInt(String number) {

        if (number == null || number.isBlank()) {
            return false;
        }

        try {
            new BigInteger(number.strip());
            return true;

        } catch (NumberFormatException e) {
            return false;
        }
    }


    /*
     * Checks whether a string represents a valid decimal number.
     *
     * Examples:
     * 123.45       -> true
     * -123.45      -> true
     * 123          -> true
     * 1.2E5        -> true
     * NaN          -> false
     * Infinity     -> false
     * abc          -> false
     */
    public static boolean IsStringDecimal(String number) {

        if (number == null || number.isBlank()) {
            return false;
        }

        try {
            new BigDecimal(number.strip());
            return true;

        } catch (NumberFormatException e) {
            return false;
        }
    }
}