package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;
public enum VariableTypes {
    numeric, string, decimal, date, time, dateTime;
    
    public boolean isItMyType(String type)
    {
        if(this.toString().toLowerCase().equals(type.toLowerCase()))
            return true;
        else
            return false;
    }
}
