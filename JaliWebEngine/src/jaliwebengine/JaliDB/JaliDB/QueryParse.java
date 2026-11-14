package jaliwebengine.JaliDB.JaliDB;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import jaliwebengine.JaliDB.JaliDB.DataBaseInstructions.*;

public class QueryParse {
    
    public static boolean InstructionDistrobuter(String command)
    {
        boolean commandFound = false;
        
        commandFound = CreateInstructions.CreateInstructionFamily(command) || commandFound;
        commandFound = DropInstruction.DropInstructionFamily(command) || commandFound;
        commandFound = InsertInstruction.insertInstructionFamily(command) || commandFound;
        commandFound = SelectInstruction.selectInstructionFamily(command) || commandFound;
        commandFound = UpdateInstruction.updateInstructionFamily(command) || commandFound;
        return commandFound;
    }
   
    
    
}
