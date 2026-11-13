package jaliwebengine.JaliDB.JaliDB;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import jaliwebengine.JaliDB.JaliDB.DataBaseInstructions.CreateInstructions;

public class QueryParse {
    
    public static boolean InstructionDistrobuter(String command)
    {
        boolean commandFound = false;
        
        commandFound = CreateInstructions.CreateInstructionFamily(command) || commandFound;
        //commandFound = dropInstructionFamily(instructionList) || commandFound;
        return commandFound;
    }
   
    
    public static boolean dropInstructionFamily(ArrayList<String> iL)
    {
        if(iL.get(0).equals("drop"))
        {
            if(iL.size() == 3 && iL.get(1).equals("table")) //this is table creation
            {
            String tableName = iL.get(2);

                try{
                Path tablesRoute = Paths.get("tablesFolder/" + tableName);
                Path propertiesFileRoute = Paths.get(tablesRoute.toString(), tableName + "_properties.txt");
                Path dataFileRoute = Paths.get(tablesRoute.toString(), tableName + "_data.txt");
                Path indexFileRoute = Paths.get(tablesRoute.toString(), tableName + "_primaryKeyIndex.txt");

                Files.deleteIfExists(propertiesFileRoute); 
                Files.deleteIfExists(dataFileRoute); 
                Files.deleteIfExists(indexFileRoute);     
                Files.delete(tablesRoute);
                }
                catch(IOException ex)
                {
                    System.out.println("something went wrong during the HardDrive trying to delete files of the table selected for dropping\n"
                                   +ex.toString());
                }
                System.out.println("table successfully dropped");
            }
            else if(iL.get(1).equals("table"))
            {
                System.out.println("invalid parameter count");
            }
            return true;
        }
        return false;
    }
}
