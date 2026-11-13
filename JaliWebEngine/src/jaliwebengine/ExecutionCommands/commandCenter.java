package jaliwebengine.ExecutionCommands;

import jaliwebengine.JaliDB.JaliDB.QueryParse;
import java.io.BufferedReader;
import java.io.InputStreamReader;

public class commandCenter {
    
    public static void CLIUserInput()
    {
        Thread inputThread = new Thread(()->{
            
            try(BufferedReader userInputReader = new BufferedReader(new InputStreamReader(System.in)))
            {
            
                String line;
                System.out.println("ADMIN JALI DB COMMAND : -->  \n");
                while((line = userInputReader.readLine()) != null)
                {
                    if(line.toLowerCase().equals("shutdown")) break;
                    commandParsingExecuter(line);
                    System.out.println("\nADMIN JALI DB COMMAND : -->  \n");
                }
            }
            catch(Exception e)
            {
                System.out.println("there was a problem in CLIUserInput Trying to set up thread and get user input \n"
                                 + "the Error : \n" + e.toString());
            }
        });
        
        inputThread.start(); 
    }
    
    
    public static void commandParsingExecuter(String commandInp)
    {
    
        String command = commandInp.toLowerCase().replaceAll(" {2,}", " ");
        boolean commandFound = false;
        
        commandFound = systemCommands.printQuery(command) || commandFound;
        commandFound = QueryParse.InstructionDistrobuter(command) || commandFound;
         
        
        if(!commandFound)
        {
            System.out.println("command not found");
        }
    }
}


