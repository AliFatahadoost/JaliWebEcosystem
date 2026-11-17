package JaliDB.QueryInstructionFactories;

import JaliDB.Utils.DBDataTypeEnum;
import JaliDB.Utils.textCursor;
import jaliwebengine.JaliWebEngine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;

public class CreateInstructionFactory {
    
    public static class columnInformation
    {
    
        public String columnName;
        public DBDataTypeEnum dataType;
        public int dataTypeBytes;
        public ArrayList<String> properties;
        
        public columnInformation(String columnName, String dataTypeInp)
        {
            this.columnName = columnName;
            String dataType = dataTypeInp.trim();
            boolean rightType = false;
            for(DBDataTypeEnum type : DBDataTypeEnum.values())
            {
                if(dataType.toLowerCase().contains(type.nameInDB.toLowerCase()))
                {
                    if(dataType.toLowerCase().startsWith(type.nameInDB.toLowerCase() + "(") && dataType.toLowerCase().endsWith(")"))
                    {
                        if(!type.canAcceptPrecision){
                            System.out.println("the column " + columnName + " cannot accept a percision point");
                            break;
                        }
                        if(textCursor.isInt(dataType.substring(dataType.indexOf(type.nameInDB + "(") + (type.nameInDB + "(").length(), dataType.indexOf(")"))))
                            dataTypeBytes = Integer.parseInt(dataType.substring(dataType.indexOf(type.nameInDB + "(") + (type.nameInDB + "(").length(), dataType.indexOf(")")));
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
            
            this.properties = new ArrayList<>();
        }
        
        public void addPropertie(String propertie)
        {
            this.properties.add(propertie);
        }
    }
    
    public static boolean ParseCreateCommand(String commandInp)
    {
        if(commandInp.toLowerCase().contains("create"))
        {
            textCursor command = new textCursor(commandInp.substring(commandInp.toLowerCase().indexOf("create") 
                                  , (commandInp.indexOf(";") != -1)? commandInp.indexOf(";") : (commandInp.length() - 1)));
            command.getNextWord();
            if(command.showNextWord().toLowerCase().equals("table"))
            {
                command.getNextWord();
                String tableName = command.getNextWord();
                if(!(command.getNextWord().equals("(")))
                {
                    System.out.println("couldn't find the opening \" ( \" after the CREATE TABLE " + tableName + " to declare the columns");
                    return true;
                }
                
                ArrayList<columnInformation> columns = new ArrayList<>();
                boolean shouldCreateColumn = true;
                for(String word = command.getNextWord(); !(word.equals(")")) ; word=command.getNextWord())
                {
                    if(word.equals(""))
                    {
                        System.out.println("couldn't find the closing \" ) \" after the CREATE TABLE " + tableName + " to find the end of the column List");
                        return true;
                    }
                    
                    if(word.equals(","))
                    {
                        shouldCreateColumn = true;
                        continue;
                    }
                    
                    if(shouldCreateColumn)
                    {
                        columnInformation column;
                        try{
                        column = new columnInformation(word, (command.showNextWord().toLowerCase().equals("string"))?
                                (command.getNextWord().toLowerCase() + command.getNextWord() + command.getNextWord()+command.getNextWord()) : command.getNextWord().toLowerCase());
                        }
                        catch(Exception e)
                        {
                        
                            System.out.println("something went wrong during the creation of column " + e.toString());
                            return true;
                        
                        }
                        
                        columns.add(column);
                        shouldCreateColumn = false;
                    }
                    else
                    {
                        if(word.toLowerCase().equals("not") && command.showNextWord().toLowerCase().equals("null"))
                        {
                            command.getNextWord();
                            columns.get(columns.size()-1).addPropertie("NOT NULL");
                        }
                        else
                        if(word.toLowerCase().equals("auto") && command.showNextWord().toLowerCase().equals("increment"))
                        {
                            command.getNextWord();
                            columns.get(columns.size()-1).addPropertie("AUTO INCREMENT");
                        }
                        else
                        if(word.toLowerCase().equals("primary") && command.showNextWord().toLowerCase().equals("key"))
                        {
                            command.getNextWord();
                            columns.get(columns.size()-1).addPropertie("PRIMARY KEY");
                        }
                        else
                        if(word.toLowerCase().equals("unique"))
                        {
                            columns.get(columns.size()-1).addPropertie("UNIQUE");
                        }
                        else
                        if(word.toLowerCase().equals("check"))
                        {
                            String temp = word.toUpperCase();
                            for(String i = command.getNextWord(); i.equals(")"); i = command.getNextWord())
                            {
                                if(i.equals(""))
                                {
                                    System.out.println("no closing tag for the check constraint");
                                    return true;
                                }
                                
                                temp = temp + i;
                                
                            }
                            command.getNextWord();
                            columns.get(columns.size()-1).addPropertie(temp + ")");
                        }
                        else
                        {
                            System.out.println("unRecognised Constraint was in the given Query : " + word);
                            return true;
                        }
                    }
                }
                
                String JaliDBInstruction = "[\nINSTRUCTION:CREATE,INSTRUCTION_TYPE:CREATE_TABLE,TABLE_NAME:" + tableName + ",COLUMN_COUNT:"
                                           +columns.size()+"\n,";
                int columnIndex = 0;
                for(columnInformation column : columns)
                {
                    columnIndex ++;
                    JaliDBInstruction = JaliDBInstruction + "COLUMN_NAME" + ":" + column.columnName + ",COLUMN_DATA_TYPE" 
                    + ":" + column.dataType.toString() +
                    ((column.dataType.canAcceptPrecision && column.dataTypeBytes != column.dataType.byteCount)?("("+ column.dataTypeBytes +")"): "")
                    + ",CONSTRAINTS:{";
                    
                    for(String property : column.properties)
                    {
                        JaliDBInstruction = JaliDBInstruction + property +"," ;
                    }
                    
                    JaliDBInstruction = JaliDBInstruction.substring(0 , JaliDBInstruction.length() - 1);
                    JaliDBInstruction = JaliDBInstruction + "}\n," ;
                }
                JaliDBInstruction = JaliDBInstruction.substring(0 , JaliDBInstruction.length() - 1);
                JaliDBInstruction = JaliDBInstruction + "]\n" ;
                
                System.out.println(JaliDBInstruction);
                
                Path queueFolder = Paths.get(JaliWebEngine.selectedDB+"QueueFolder");
                Path queueFile = Paths.get(queueFolder.toString(), "TableCreationQueue.txt");
                
                try
                {
                
                    if(!Files.exists(queueFolder))
                        Files.createDirectories(queueFolder);
                    
                    if(!Files.exists(queueFile))
                        Files.createFile(queueFile);
                    
                    Files.write(queueFile, JaliDBInstruction.getBytes(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                
                }
                catch (Exception e)
                {
                    System.out.println("during adding table creation to the queue something went wrong : " + e.toString());
                }
            }
            else
            if(command.showNextWord().toLowerCase().equals("database"))
            {
                command.getNextWord();
                String dataBaseName = command.getNextWord();
                
                try
                {
                    Path newDB = Paths.get(dataBaseName+"_DB");
                    
                    if(!Files.exists(newDB))
                    {
                        Files.createDirectories(newDB);
                        Files.createDirectories(Paths.get(newDB.toString() + "/tables"));
                        Files.createDirectories(Paths.get(newDB.toString() + "/procedures"));
                    }
                    System.out.println("dataBase created");
                
                }
                catch (Exception e)
                {
                    System.out.println("something went wrong during the creation of DB: " + e.toString());
                }
                
                return true;
            }
            System.out.println(command.showNextWord().toLowerCase());
            
            
            return true;
        }
        return false;
    }
}
