package jaliwebengine.JaliDB.Templates;

import java.util.ArrayList;

public class ColumnTemplates {
    
    String columnName;
    DataTypeTemplates type;
    
    
    public ColumnTemplates(String columnName, DataTypeTemplates type)
    {
        this.columnName = columnName;
        this.type = type;
    }
    
    
    public int getColumnByteSize()
    {
        return this.type.byteSize;
    }
}
