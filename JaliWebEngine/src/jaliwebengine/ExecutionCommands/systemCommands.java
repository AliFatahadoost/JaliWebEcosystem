package jaliwebengine.ExecutionCommands;

public class systemCommands {
    public static boolean printQuery(String commandInp)
    {
        String command = commandInp;
        if( command.toLowerCase().contains("print") )
        {
            command = command.substring(command.toLowerCase().indexOf("print"));
            if(command.indexOf("\"") == -1 && command.indexOf("\\") == command.indexOf("\"") - 1)
            {
                System.out.println("ERROR there was no \' \" \' after your print command!\n how should i know what are you printing");
                return true;
            }
            
            int startOfText = command.indexOf("\"");
                 
            if(!command.substring(command.toLowerCase().indexOf("print") + 5, startOfText).equals(" "))
            {
                System.out.println("ERROR there was something between the TEXT and print command");
                return true;
            }
            int endOfText = command.substring(startOfText + 1).indexOf("\"") + 1 + startOfText;
            
            while( command.charAt(endOfText - 1) == '\\' && command.charAt(endOfText - 2) != '\\')
            {
                endOfText = command.substring(endOfText + 1).indexOf("\"") + 1 + endOfText;
                if(command.substring(endOfText + 1).indexOf("\"") == -1)
                {
                    System.out.println("ERROR there was no \' \" \' after your TEXT for print command!\n how should i know where is your text ending");
                    return true;
                }
            }
            
            System.out.println(command.substring(startOfText + 1, endOfText));
            return true;
        }
        else
        {
            return false;
        }
    }
}
