package jaliwebengine;

import JaliDB.QueryInstructionFactories.CreateInstructionFactory;

public class JaliWebEngine {

    public static void main(String[] args) {
        
        String text = "CREATE TABLE MAIN_USER (ID NUMERIC NOT NULL PRIMARY KEY UNIQUE AUTO INCREMENT, NAME STRING(50) NOT NULL UNIQUE , PASSWORD STRING(100) NOT NULL);";
        CreateInstructionFactory.ParseCreateCommand(text);
        
    }
    
}
