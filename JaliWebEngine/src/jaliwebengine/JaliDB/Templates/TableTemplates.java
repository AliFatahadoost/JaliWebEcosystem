package jaliwebengine.JaliDB.Templates;

import static jaliwebengine.JaliDB.Templates.DataTypeTemplates.loadDataTypeFromMetaData;
import jaliwebengine.JaliUtils.DirectoryManager;
import java.util.ArrayList;

public class TableTemplates {
    
    String tableName;
    ArrayList<ColumnTemplates> columns;
    DirectoryManager tableBaseDir;
    ArrayList<ConstraintsTemplates> constraints;
    
    public TableTemplates(String tableName, ArrayList<ColumnTemplates> columns
                        , DirectoryManager dataBaseDir, ArrayList<ConstraintsTemplates> constraints) throws Exception
    {
        this.tableName = tableName;
        this.tableBaseDir = dataBaseDir.createInnerDir(tableName);
        
        this.columns = new ArrayList<>();
        ArrayList<ColumnTemplates> column = new ArrayList<>();
        column.add(new ColumnTemplates("system_made_row_id", loadDataTypeFromMetaData("numeric(10)")));
        column.add(new ColumnTemplates("system_made_is_deleted", loadDataTypeFromMetaData("boolean(1)")));
        column.add(new ColumnTemplates("system_made_row_threadLock_id", loadDataTypeFromMetaData("numeric(10)")));
        for(ColumnTemplates e : columns)
        {
            column.add(e);
        }
        this.columns = column;
        for(ConstraintsTemplates c : constraints)
        {
            for(ColumnTemplates col : c.columnNames.values())
            {
                if(!this.columns.contains(col))
                    throw new Exception("some of the constraints had a column which this table doesn't have column : " + col.columnName 
                                       +" constraint : " + c.constraint.getName());
            }
        }
        
        if(column.isEmpty())
            throw new Exception("no columns were passed for table Creation");
        
        this.constraints = constraints;
        
        tableBaseDir.createInnerFile("tableMD.bin");
        tableBaseDir.getFile("tableMD.bin").appendToFile("table_name:"+this.tableName+"\n");
        
        int totalRowByte = 0;
        for(ColumnTemplates c : this.columns)
            totalRowByte += c.getColumnByteSize();
        
        tableBaseDir.getFile("tableMD.bin").appendToFile("row_byte_size:"+totalRowByte+"\ncolumns:\n");
        
        for(ColumnTemplates c : this.columns)
            tableBaseDir.getFile("tableMD.bin").appendToFile(c.columnName+"\n");
        
        tableBaseDir.getFile("tableMD.bin").appendToFile("constraints:"+"\n");
        
        for(ConstraintsTemplates c : this.constraints)
            tableBaseDir.getFile("tableMD.bin").appendToFile(c.toString()+"\n");
    }
    
}
