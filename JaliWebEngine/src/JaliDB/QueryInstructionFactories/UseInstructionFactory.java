package JaliDB.QueryInstructionFactories;

import JaliDB.Utils.textCursor;
import jaliwebengine.JaliWebEngine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class UseInstructionFactory {
    
    public static Boolean ParseUseCommand(String commandInp)
    {
    
        if(commandInp.toLowerCase().contains("use"))
        {
            textCursor command = new textCursor(commandInp.substring(commandInp.toLowerCase().indexOf("use") 
                                  , (commandInp.indexOf(";") != -1)? commandInp.indexOf(";") : (commandInp.length() - 1)));
            command.getNextWord();
            if(command.getNextWord().toLowerCase().equals("database"))
            {
                
                String dataBaseName = command.showNextWord();
                
                try
                {
                    Path newDB = Paths.get(dataBaseName+"_DB");
                    
                    if(!Files.exists(newDB))
                    {
                        System.out.println("couldn't find the said DB");
                        return true;
                    }
                    
                    JaliWebEngine.selectedDB = newDB.toString() + "/";
                
                }
                catch (Exception e)
                {
                    System.out.println("something went wrong during the creation of DB: " + e.toString());
                }
                
                return true;
            }
            
            
            return true;
        }
        return false;
    
    }
    
}
