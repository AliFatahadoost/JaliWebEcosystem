package jaliwebengine;

import JaliDB.InstructionCompilerEngine.CreateTableQueueExecutionEngine;
import JaliDB.InstructionCompilerEngine.InsertToTableQueueExecutionEngine;
import JaliDB.QueryInstructionFactories.*;

public class JaliWebEngine {
    
    public static String selectedDB = "";
    
    public static void main(String[] args) {
        
        String text3 = "CREATE DATABASE MYDATABASE;";
        String text2 = "USE DATABASE MYDATABASE;";
        String text1 = "CREATE TABLE MAIN_USER (ID NUMERIC NOT NULL PRIMARY KEY UNIQUE AUTO INCREMENT, NAME STRING(15) UNIQUE NOT NULL , PASSWORD STRING(5) NOT NULL, column1 String(30)"
                + "     ,column2 numeric, column3 string(15) unique, column4 NUMERIC, column5 NUMERIC);".toUpperCase();
        String text4;
        
        CreateInstructionFactory.ParseCreateCommand(text3);
        UseInstructionFactory.ParseUseCommand(text2);
        CreateInstructionFactory.ParseCreateCommand(text1);
        CreateTableQueueExecutionEngine.readInstructionsCreateTable();
        
        
        for(int i = 0; i < 100000; i ++){
            text4 = "INSERT INTO MAIN_USER (NAME, PASSWORD, COLUMN1, COLUMN2, COLUMN3, COLUMN4, COLUMN5) VALUES (`ALI"+i+"`, `M3A`, `HI-HOW-ARE-YOU-DOING"+i+"` "+ ", "+i+", `morteza"+i+"`, "+i+", "+i+");";
            InsertInstructionFactory.ParseInsertCommand(text4);
        }
        
        InsertToTableQueueExecutionEngine.readInstructionInsertToTable();
        
    }
    
}
