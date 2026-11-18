package JaliDB.Utils;

public enum DBDataTypeEnum {
    
    String(255, "string", true), 
    Int(4, "int", false), 
    Numeric(12, "numeric", true), 
    Decimal(6 ,"decimal", true), 
    Float(5, "float", false), 
    Boolean(1, "bool", false), 
    Date(10, "date", false), // 1398/03/24
    Time(8, "time", false), // 23:10:43
    DateTime(19 , "datetime", false); // 1398/03/24-23:10:43
    
    public boolean canAcceptPrecision;
    public int byteCount;
    public String nameInDB;
    
    
    DBDataTypeEnum(int byteCount, String nameInDB, boolean canAcceptPrecision)
    {
        this.byteCount = byteCount;
        this.nameInDB = nameInDB;
        this.canAcceptPrecision = canAcceptPrecision;
    }
    
    public static DBDataTypeEnum getTypeByName(String dataTypeName)
    {
        for(DBDataTypeEnum type : DBDataTypeEnum.values())
        {
            if(type.nameInDB.toLowerCase().equals(dataTypeName))
            {
            
                return type;
            
            }
        }
        
        return null;
    }
    
    public static boolean canDataFitInType(String data, DBDataTypeEnum type)
    {
        
        if(data.toLowerCase().equals("null"))
            return true;
    
        if(data.startsWith("`") && data.endsWith("`") && type.equals(String))
            return true;
        
        if(data.contains("`") && !type.equals(String))
            return false;
        
        if(textCursor.isInt(data))
        {
            if(data.length() <= 4 && type.equals(Int))
                return true;
            else if (type.equals(Numeric))
                return true;
        }
        
        if(data.contains("."))
        {
            String[] twoHalf = {data.substring(0, data.indexOf(".")), data.substring(data.indexOf(".")) + 1};
            if(textCursor.isInt(twoHalf[0]) && textCursor.isInt(twoHalf[1]))
            {
                if(data.length() <= 5 && type.equals(Float))
                    return true;
                else if(type.equals(Decimal))
                    return true;
            }
        }
        
        if((data.toLowerCase().equals("true") || data.toLowerCase().equals("false") && type.equals(Boolean)))
            return true;
        
        if(data.matches("\\d{4}/\\d{2}/\\d{2}") && type.equals(Date))
            return true;

        if(data.matches("\\d{2}:\\d{2}:\\d{2}") && type.equals(Time))
            return true;

        if(data.matches("\\d{4}/\\d{2}/\\d{2}-\\d{2}:\\d{2}:\\d{2}") && type.equals(DateTime))
            return true;
        
        
        return false;
    }
    
    public static int getByteCount(String dataType)
    {
    
        int totalByteCount = 0;
        
        
        
        return totalByteCount;
    }
    
}
