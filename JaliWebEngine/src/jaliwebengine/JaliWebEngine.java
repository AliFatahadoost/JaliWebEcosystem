package jaliwebengine;

import JaliDB.InstructionCompilerEngine.CreateTableQueueExecutionEngine;
import JaliDB.QueryInstructionFactories.*;

public class JaliWebEngine {
    
    public static String selectedDB = "";
    
    public static void main(String[] args) {
        
        String text3 = "CREATE DATABASE MYDATABASE;";
        String text2 = "USE DATABASE MYDATABASE;";
        String text1 = "CREATE TABLE MAIN_USER (ID NUMERIC NOT NULL PRIMARY KEY UNIQUE AUTO INCREMENT, NAME STRING(50) NOT NULL UNIQUE , PASSWORD STRING(100) NOT NULL);";
        String text4 = "INSERT INTO MAIN_USER (NAME, PASSWORD) VALUES (`ALI`, `M3A`);";
        
        CreateInstructionFactory.ParseCreateCommand(text3);
        UseInstructionFactory.ParseUseCommand(text2);
        CreateInstructionFactory.ParseCreateCommand(text1);
        InsertInstructionFactory.ParseInsertCommand(text4);
        CreateTableQueueExecutionEngine.readInstructionsCreateTable();
        
    }
    
}
