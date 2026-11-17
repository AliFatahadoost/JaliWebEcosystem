package JaliDB.Utils;

public enum DBDataTypeEnum {
    
    String(255, "string", true), 
    Int(4, "int", false), 
    Numeric(4, "numeric", true), 
    Decimal(8 ,"decimal", true), 
    Float(4, "float", false), 
    Boolean(1, "bool", false), 
    Date(10, "date", false), 
    Time(8, "time", false), 
    DateTime(19 , "datetime", false);
    
    public boolean canAcceptPrecision;
    public int byteCount;
    public String nameInDB;
    
    
    DBDataTypeEnum(int byteCount, String nameInDB, boolean canAcceptPrecision)
    {
    
        this.byteCount = byteCount;
        this.nameInDB = nameInDB;
        this.canAcceptPrecision = canAcceptPrecision;
        
    }
    
    public static int getByteCount(String dataType)
    {
    
        int totalByteCount = 0;
        
        
        
        return totalByteCount;
    }
    
}
