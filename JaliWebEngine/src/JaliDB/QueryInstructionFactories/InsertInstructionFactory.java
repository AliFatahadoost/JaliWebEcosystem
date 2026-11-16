package JaliDB.QueryInstructionFactories;

import JaliDB.Utils.textCursor;
import jaliwebengine.JaliWebEngine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;

public class InsertInstructionFactory {
    
    
    
    public static boolean ParseInsertCommand(String commandInp)
    {
        if(commandInp.toLowerCase().contains("insert"))
        {
            textCursor c = new textCursor(commandInp.substring(commandInp.toLowerCase().indexOf("insert") 
                                  , (commandInp.indexOf(";") != -1)? commandInp.indexOf(";") : (commandInp.length() - 1)));
            c.getNextWord();
            
            if(c.getNextWord().toLowerCase().equals("into"))
            {
            
                ArrayList<String> cL = new ArrayList<>(); //cL stands for Column List
                ArrayList<String> vL = new ArrayList<>(); //vL stands for Value List
                String tableName = c.getNextWord();
                for(String i = c.showNextWord(); !(i.equals(")")); i=c.getNextWord())
                {
                    if(i.equals(""))
                    {
                        System.out.println("no closing paranthesis for the column List of the inserts missing : ) ");
                        return true;
                    }
                    if(i.equals("(") || i.equals(","))
                        continue;
                    
                    cL.add(i);
                }
                
                if(!c.getNextWord().toLowerCase().equals("values"))
                {
                    System.out.println("you haven't used the values keyword to declare the start of your insert query");
                    return true;
                }
                
                for(String i = c.showNextWord(); !(i.equals(")")); i=c.getNextWord())
                {
                    if(i.equals(""))
                    {
                        System.out.println("no closing paranthesis for the column List of the inserts missing : ) ");
                        return true;
                    }
                    if(i.equals("(") || i.equals(","))
                        continue;
                    
                    vL.add(i);
                }
                
                
                
                if(cL.size() != vL.size())
                {
                    System.out.println("the number of Values and Columns are not the same");
                    return true;
                }
                
                String JaliDBInstruction = "[\nINSTRUCTION:INSERT,INSTRUCTION_TYPE:INSERT_TO_TABLE,TABLE_NAME:" + tableName + "\n,";
                int columnIndex = 0;
                
                
                for(String column : cL)
                {
                    columnIndex ++;
                    JaliDBInstruction = JaliDBInstruction + "COLUMN_NAME" + columnIndex + ":" + column + ",COLUMN_VALUE" + columnIndex 
                                        + ":" + vL.get(columnIndex-1) + "\n,";
                    
                    
                }
                JaliDBInstruction = JaliDBInstruction.substring(0 , JaliDBInstruction.length() - 1);
                JaliDBInstruction = JaliDBInstruction + "]\n" ;
                
                System.out.println(JaliDBInstruction);
                
                Path queueFolder = Paths.get(JaliWebEngine.selectedDB+"QueueFolder");
                Path queueFile = Paths.get(queueFolder.toString(), "InsertQueue.txt");
                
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
                    System.out.println("during adding Insert to the queue something went wrong : " + e.toString());
                }
            
            }
            else
            {
                System.out.println("INSERT instruction was ran without the into Keyword");
            }
            
            return true;    
        }
        return false;
    }
}
