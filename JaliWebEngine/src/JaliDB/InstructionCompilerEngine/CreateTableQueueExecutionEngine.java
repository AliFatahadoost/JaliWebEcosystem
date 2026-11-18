package JaliDB.InstructionCompilerEngine;

import JaliDB.Utils.DBDataTypeEnum;
import JaliDB.Utils.textCursor;
import jaliwebengine.JaliWebEngine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;



public class CreateTableQueueExecutionEngine {

    static List<String> tableCreationInstructions;
    
    public static class column
    {
    
        public String columnName;
        public DBDataTypeEnum dataType;
        public int dataTypeBytes;
        public ArrayList<String> constraints;
        
        public column(String columnName, String dataTypeInp)
        {
            this.columnName = columnName;
            String dataType = dataTypeInp.trim();
            boolean rightType = false;
            for(DBDataTypeEnum type : DBDataTypeEnum.values())
            {
                if(dataType.toLowerCase().contains(type.nameInDB.toLowerCase()))
                {
                    if(dataType.toLowerCase().startsWith(type.nameInDB.toLowerCase() + "(") && dataType.endsWith(")"))
                    {
                        if(!type.canAcceptPrecision)
                        {
                            System.out.println("the column " + columnName + " cannot accept a percision point");
                            break;
                        }
                        if(textCursor.isInt(dataType.substring(dataType.indexOf(type.nameInDB + "(") + (type.nameInDB + "(").length() + 1, dataType.indexOf(")"))))
                            dataTypeBytes = Integer.parseInt(dataType.substring(dataType.indexOf(type.nameInDB + "(") + (type.nameInDB + "(").length() + 1, dataType.indexOf(")")));
                        else
                        {
                            System.out.println("bytes passed for column" + columnName + " was not an Integer Number");
                            break;
                        }
                    }
                    else
                        dataTypeBytes = type.byteCount;
                    
                    this.dataType = type;
                    rightType = true;
                }
            }
            
            if(!rightType)
            {
            
                throw new IllegalArgumentException("the Column DataTypes had some problems in declartion check the before messages");
            
            }
            
            this.constraints = new ArrayList<>();
        }
        
        public void addPropertie(String propertie)
        {
            this.constraints.add(propertie);
        }
        
        
        public void constraintOptimization()
        {
        
            if(this.constraints.contains("PRIMARY KEY"))
            {
                for(int i = 0; i < this.constraints.size(); i++)
                {
                    if(this.constraints.get(i).equals("NOT NULL") || this.constraints.get(i).equals("AUTO INCREMENT") || this.constraints.get(i).equals("UNIQUE"))
                    {
                        this.constraints.set(i,"#REMOVED#");
                    }
                }
            }
            else
            if(this.constraints.contains("AUTO INCREMENT"))
            {
                for(int i = 0; i < this.constraints.size(); i++)
                {
                    if(this.constraints.get(i).equals("NOT NULL") || this.constraints.get(i).equals("UNIQUE"))
                    {
                        this.constraints.set(i,"#REMOVED#");
                    }
                }
            }
            
            this.constraints.removeIf("#REMOVED#"::equals);
        
        }
    }
    
    private static class table
    {
        String tableName;
        ArrayList<column> columns;
        
        table()
        {
            columns = new ArrayList<>();
        }
    }
    
    public static void readInstructionsCreateTable()
    {
        String instruction;
        String instructionType;
        String TableName;
        int columnCount;
        
        table Table = new table();
        
        Path tableCreationInstruction = Paths.get(JaliWebEngine.selectedDB + "QueueFolder","TableCreationQueue.txt");
        
        try {
            tableCreationInstructions = Files.readAllLines(tableCreationInstruction);
        } catch (IOException e) {
            System.out.println("something went wrong during reading the TableCreationQueue : " + e.toString());
        }
        boolean instructionLine = true;
        boolean onRewrite = false;
        String reWrite = "";
        for(String line : tableCreationInstructions)
        {
        
            if(line.equals("[") || line.isBlank())
                continue;
            if(line.equals("]") || onRewrite){
                if(onRewrite)
                {
                    
                    reWrite = reWrite + line + "\n";
                }
                else if (createTableOnDrive(Table))
                {
                    
                    onRewrite = true;
                    
                }
                else
                {
                    break;
                }
            }
            
            if(instructionLine && line.contains("INSTRUCTION"))
            {
                instructionLine = false;
                String temp = line;
                instruction = temp.substring(temp.indexOf("INSTRUCTION:") + "INSTRUCTION:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                instructionType = temp.substring(temp.indexOf("INSTRUCTION_TYPE:") + "INSTRUCTION_TYPE:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                TableName = temp.substring(temp.indexOf("TABLE_NAME:") + "TABLE_NAME:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                columnCount = Integer.parseInt(temp.substring(temp.indexOf("COLUMN_COUNT:") + "COLUMN_COUNT:".length()));
                Table.tableName = TableName;
            }   
            else if(!line.isBlank() && !(line.equals("]") || line.equals("[")))
            {
                String temp = line.substring(1);
                String columnName = temp.substring(temp.indexOf("COLUMN_NAME:") + "COLUMN_NAME:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                String columnDataType = temp.substring(temp.indexOf("COLUMN_DATA_TYPE:") + "COLUMN_DATA_TYPE:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                String constraintsList = temp.substring(temp.indexOf("CONSTRAINTS:") + "CONSTRAINTS:".length());
                
                column Column = new column(columnName, columnDataType);

                constraintsList = constraintsList.replace("{", ",").replace("}", ",");
                String[] constraints = constraintsList.split(",", -1);
                
                for(String constraint : constraints)
                {
                    if(!constraint.equals(""))
                    {
                        Column.constraints.add(constraint);
                    }
                }
                
                Column.constraintOptimization();
                Table.columns.add(Column);
                
            }
        }
        
        
        try {
            Files.write(tableCreationInstruction, reWrite.getBytes());
        } catch (IOException e) {
            System.out.println("something went wrong during removing the instruction done from the queue : " + e.toString());
        }
    }
    
    private static boolean createTableOnDrive(table Table)
    {

        Path tablesDir = Paths.get(JaliWebEngine.selectedDB + "tables/" + Table.tableName);
        try{
            
            if(Files.exists(tablesDir))
            {
                System.out.println("table already Exists !!!");
                return false;
            }
            
            Files.createDirectories(tablesDir);
            
            Path tableIndexDir = Paths.get(tablesDir.toString()+"/indexes");
            Path tableDataFile = Paths.get(tablesDir.toString(),"Data.txt");
            
            Path tablePropertiesFile = Paths.get(tablesDir.toString(),"Properties.txt");

            int totalBytesPerRow = 0;
            
            for(column Column : Table.columns)
            {
                totalBytesPerRow += Column.dataTypeBytes + 1;
            }
            totalBytesPerRow -= 1;
            
            Files.createDirectories(tableIndexDir);
            
            String content = "each_row_total_bytes:"+totalBytesPerRow+";\n";
            content = content + "table_name:"+Table.tableName+";\n[\n";
            
            for(column Column : Table.columns)
            {
                content = content + "column_name:"+Column.columnName+";\n";
                content = content + "column_data_type:"+Column.dataType+";\n";
                content = content + "column_dedicated_bytes:"+Column.dataTypeBytes+";\n";
                for(String constraint : Column.constraints){
                content = content + "column_constraint_list:"+ constraint +";\n";
                }
            }
            content = content + "]\n";
            if(!Files.exists(tablePropertiesFile))
            {
                Files.createFile(tablePropertiesFile);
                Files.write(tablePropertiesFile, content.getBytes());
            }
            Path systemIndexFile;
            
            for(column Column : Table.columns){
                if(Column.constraints.contains("PRIMARY KEY")){
                    systemIndexFile = Paths.get(tableIndexDir.toString(),"numericIndex_"+ Column.columnName +".txt");
                    Files.createFile(systemIndexFile);
                    Files.write(systemIndexFile, "current_index:0;".getBytes());
                    continue;
                }
                if(Column.constraints.contains("AUTO INCREMENT")){
                    systemIndexFile = Paths.get(tableIndexDir.toString(),"numericIndex_"+ Column.columnName +".txt");
                    Files.createFile(systemIndexFile);
                    Files.write(systemIndexFile, "current_index:0;".getBytes());
                    continue;
                }
                if(Column.constraints.contains("UNIQUE")){
                    systemIndexFile = Paths.get(tableIndexDir.toString(),"uniquenessMap_"+ Column.columnName +".txt");
                    Files.createFile(systemIndexFile);
                    continue;
                }
                
                
            }
            Files.createFile(tableDataFile);
            
        
        } catch (IOException e) {
            System.out.println("something went wrong during creation of the Table on hardWare : " + e.toString());
            return false;
        }
        
        return true;
    }
    
}
