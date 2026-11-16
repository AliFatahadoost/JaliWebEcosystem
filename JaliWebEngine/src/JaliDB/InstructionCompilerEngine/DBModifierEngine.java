package JaliDB.InstructionCompilerEngine;

import jaliwebengine.JaliWebEngine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;



public class DBModifierEngine {

    static List<String> tableCreationInstructions;
    
    private static class column
    {
        String columnName;
        String columnDataType;
        ArrayList<String> constraints;
        
        column()
        {
            constraints = new ArrayList<>();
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
        
        Path tableCreationInstruction = Paths.get(JaliWebEngine.selectedDB + "QueueFolder"," TableCreationQueue.txt");
        
        try {
            tableCreationInstructions = Files.readAllLines(tableCreationInstruction);
        } catch (IOException e) {
            System.out.println("something went wrong during reading the TableCreationQueue : " + e.toString());
        }
        boolean instructionLine = true;
        for(String line : tableCreationInstructions)
        {
        
            if(line.equals("["))
                continue;
            if(line.equals("]"))
                break;
            
            if(line.contains("INSTRUCTION") && instructionLine)
            {
                instructionLine = false;
                String temp = line;
                instruction = temp.substring(temp.indexOf("INSTRUCTION:") + "INSTRUCTION:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                instructionType = temp.substring(temp.indexOf("INSTRUCTION_TYPE:") + "INSTRUCTION_TYPE:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                TableName = temp.substring(temp.indexOf("TABLE_NAME:") + "TABLE_NAME:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                columnCount = Integer.parseInt(temp.substring(temp.indexOf("COLUMN_COUNT:") + "COLUMN_COUNT:".length(), temp.indexOf(",")));
                temp = temp.substring(temp.indexOf(",") + 1);
                Table.tableName = TableName;
            }   
            else
            {
                String temp = line;
                String columnName = temp.substring(temp.indexOf("COLUMN_NAME:") + "COLUMN_NAME:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                String columnDataType = temp.substring(temp.indexOf("COLUMN_DATA_TYPE:") + "COLUMN_DATA_TYPE:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                String constraintsList = temp.substring(temp.indexOf("CONSTRAINTS:") + "CONSTRAINTS:".length(), temp.indexOf(","));
                temp = temp.substring(temp.indexOf(",") + 1);
                
                column Column = new column();
                Column.columnName = columnName;
                Column.columnDataType = columnDataType;
                constraintsList = constraintsList.replace("{", ",").replace("}", ",");
                String[] constraints = constraintsList.split(",", -1);
                
                for(String constraint : constraints)
                {
                    if(!constraint.equals(""))
                    {
                        Column.constraints.add(constraint);
                    }
                }
                Table.columns.add(Column);
                createTableOnDriver(Table);
            }
        }
    }
    
    private static void createTableOnDriver(table Table)
    {

        Path tablesDir = Paths.get(JaliWebEngine.selectedDB + "tables/" + Table.tableName);
        try{
        Files.createDirectories(tablesDir);
        
        Path tableIndexDir = Paths.get(tablesDir.toString()+"/indexes");
        Path tableDataFile = Paths.get(tablesDir.toString(),"Data.txt");
        Path tablePropertiesFile = Paths.get(tablesDir.toString(),"Properties.txt");
        
        
        
        
        } catch (IOException e) {
            System.out.println("something went wrong during creation of the Table on hardWare : " + e.toString());
        }
    }
    
}
