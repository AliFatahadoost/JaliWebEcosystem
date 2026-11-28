package jaliwebengine.JaliDB.Templates;

import jaliwebengine.JaliUtils.*;

public class DataTypeTemplates {
    
    
    DataTypeEnum type;
    int byteSize;
    int precision;
    
    private enum DataTypeEnum{
        Numeric("Numeric", 8), Text("Text", 255), Decimal("Decimal", 8), Date("Date", 10), Time("Time", 8), DateTime("DateTime", 19),
        DataFile("DataFile", -1), Boolean("boolean", 1);

        private final String syntaxName;
        private final int defaultByteSize;

        DataTypeEnum(String syntaxName, int defaultByteSize)
        {
            this.syntaxName = syntaxName;
            this.defaultByteSize = defaultByteSize;
        }
    }
    
    public static DataTypeTemplates loadDataTypeFromMetaData(String metaData) throws Exception
    {
        wordParser p = new wordParser(metaData);
        
        String dataTypeName = p.goToNextWord();
        p.goToNextWord();
        if(p.getCurrentWord().equals(""))
            return getDataTypeObj(dataTypeName);
        else
        if(p.getCurrentWord().equals("("))
        {
            int byteSize = Integer.parseInt(p.goToNextWord());
            
            if(p.goToNextWord().equals(","))
            {
                int precision = Integer.parseInt(p.goToNextWord());
                return getDataTypeObj(dataTypeName, byteSize, precision);
            }
            
            return getDataTypeObj(dataTypeName, byteSize);
        }
        
        throw new Exception ("invalid meta Data Estatement Couldn't extract dataType");
    }
    
    public boolean canDataBeStoredInMe(String data)
    {
        if(this.type.equals(DataTypeEnum.DataFile) || data.toLowerCase().equals("null"))
            return true;
        else 
        if(this.type.equals(DataTypeEnum.Boolean) || data.toLowerCase().equals("0") || data.toLowerCase().equals("1"))
            return true;
        else 
        if(this.type.equals(DataTypeEnum.Text) && data.startsWith("`") && data.endsWith("`") && data.length() >= 2 && data.length() <= this.byteSize)
            return true;
        else 
        if(this.type.equals(DataTypeEnum.Numeric) && isValidNumber.IsStringInt(data) && data.length() <= this.byteSize)
            return true;
        else 
        if(this.type.equals(DataTypeEnum.Decimal) && isValidNumber.IsStringDecimal(data) && data.length() <= this.byteSize)
            return true;
        else 
        if(this.type.equals(DataTypeEnum.Date) && data.matches("\\d{4}-\\d{2}-\\d{2}") && data.length() == this.byteSize)
            return true;
        else 
        if(this.type.equals(DataTypeEnum.Time) && data.matches("\\d{2}:\\d{2}:\\d{2}") && data.length() == this.byteSize)
            return true;
        else 
        if(this.type.equals(DataTypeEnum.DateTime) && data.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}") && data.length() == this.byteSize)
            return true;
        
        return false;
    }
    
    
    public String getName()
    {
        return this.type.syntaxName;
    }
    
    public int getByteSize() throws Exception
    {
        if(!this.type.equals(DataTypeEnum.DataFile))
            return this.byteSize;
        else
            throw new Exception("this is a DataFile and doesn't have a predefined size");
    }
    
    public int getprecision() throws Exception
    {
        if(this.type.equals(DataTypeEnum.Decimal))
            return this.precision;
        else
            throw new Exception("this is a non-decimal Type and doesn't have a precision point");
    }
    
    public static DataTypeTemplates getDataTypeObj(String dataTypeName) throws Exception
    {
        DataTypeTemplates dataType = new DataTypeTemplates();
        dataType.type = getTypeByName(dataTypeName);
        dataType.byteSize = dataType.type.defaultByteSize;
        
        if(dataType.type.equals(DataTypeEnum.Decimal))
        {
            dataType.precision = 2;
        }
        else{
            dataType.precision = -1;
        }
        
        return dataType;
    }
    
    public static DataTypeTemplates getDataTypeObj(String dataTypeName, int byteSize) throws Exception
    {
        DataTypeTemplates dataType = new DataTypeTemplates();
        dataType.type = getTypeByName(dataTypeName);
        
        if(dataType.type.equals(DataTypeEnum.Date) || dataType.type.equals(DataTypeEnum.DateTime) || dataType.type.equals(DataTypeEnum.Time) ||
           dataType.type.equals(DataTypeEnum.DataFile) || dataType.type.equals(DataTypeEnum.Boolean))
            throw new Exception("this DataType doesn't support a user Defined byteSize please remove the byteSize from the method input");
        
        if(byteSize < 1)
            throw new Exception("this Version of the getDataTypeObj doesn't support types without a `data size > 0`"
                    + " dataTypes if you want to save files remove the byteSize from the method call");
        
        dataType.byteSize = byteSize;
        
        if(dataType.type.equals(DataTypeEnum.Decimal))
        {
            dataType.precision = 2;
        }
        else{
            dataType.precision = -1;
        }
        
        return dataType;
    }
    
    public static DataTypeTemplates getDataTypeObj(String dataTypeName, int byteSize, int precision) throws Exception
    {
        DataTypeTemplates dataType = new DataTypeTemplates();
        dataType.type = getTypeByName(dataTypeName);
        
        if(!dataType.type.equals(DataTypeEnum.Decimal))
            throw new Exception("this version of the getDataTypeObj only support Decimal dataTypes which why it takes"
                    + " precision point if your type is anything but Decimal remove the precision points in the method call");
        
        if(byteSize < 1)
            throw new Exception("this Version of the getDataTypeObj doesn't support types without a `data size > 0`"
                    + " dataTypes if you want to save files remove the byteSize from the method call");
        
        if(precision < 1)
            throw new Exception("this Version of the getDataTypeObj doesn't support types without a `precision > 0`"
                    + " dataTypes if you want to save non-decimal data remove the precision from the method call");
        
        if(precision > byteSize - 2)
            throw new Exception("the precision declared causes the decimal points to be larger then all of the bytes placed for this"
                    + "DataType container");
        
        
        dataType.precision = precision;
        dataType.byteSize = byteSize;
        return dataType;
    }
    
    private static DataTypeEnum getTypeByName(String name) throws Exception
    {
        for(DataTypeEnum type : DataTypeEnum.values())
        {
            if(type.syntaxName.toLowerCase().equals(name.toLowerCase()))
                return type;
        }
        
        throw new Exception("given syntax name had no valid dataType");
    }
    
    @Override
    public String toString()
    {
        if(type.equals(DataTypeEnum.Decimal))
            return this.type.syntaxName+"("+byteSize+","+precision+")";
        else 
        if(type.equals(DataTypeEnum.Date) || type.equals(DataTypeEnum.DateTime) || type.equals(DataTypeEnum.Time) ||
           type.equals(DataTypeEnum.DataFile))
            return this.type.syntaxName;
        else
            return this.type.syntaxName+"("+byteSize+")";
    }
    
    public String genMetaData()
    {
        if(type.equals(DataTypeEnum.Decimal))
            return this.type.syntaxName+"("+byteSize+","+precision+")";
        else 
        if(type.equals(DataTypeEnum.Date) || type.equals(DataTypeEnum.DateTime) || type.equals(DataTypeEnum.Time) ||
           type.equals(DataTypeEnum.DataFile) || type.equals(DataTypeEnum.Boolean))
            return this.type.syntaxName;
        else
            return this.type.syntaxName+"("+byteSize+")";
    }
    
}
