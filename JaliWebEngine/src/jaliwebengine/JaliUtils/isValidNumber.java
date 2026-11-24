package jaliwebengine.JaliUtils;

public class isValidNumber {    
    public static boolean IsStringInt(String number)
    {
        try
        {
            Integer.parseInt(number);
            return true;
        }
        catch(Exception e)
        {
            return false;
        }
    }
    
    public static boolean IsStringDecimal(String number)
    {
        try
        {
            Double.parseDouble(number);
            return true;
        }
        catch(Exception e)
        {
            return false;
        }
    }
}
