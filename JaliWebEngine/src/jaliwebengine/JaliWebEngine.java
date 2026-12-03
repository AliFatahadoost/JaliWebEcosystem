package jaliwebengine;

import jaliwebengine.JaliDB.Instructions.InstructionExecutionResult;
import jaliwebengine.JaliDB.JaliDBMainEngine;
import java.nio.file.Path;

public class JaliWebEngine {
    public static void main(String[] args) throws Exception {
        
        System.out.println(System.nanoTime());
        JaliDBMainEngine engine =
                new JaliDBMainEngine(Path.of("./data/jalidb"));
        
                engine.initialize();
        System.out.println(System.nanoTime());
        try {
            
            engine.runQuery("CREATE DATABASE MAIN");
            System.out.println(System.nanoTime());
            engine.runQuery("MAIN", "CREATE TABLE USER (USER_ID NUMERIC PRIMARY KEY IDENTITY(1,1), USERNAME TEXT(100) unique NOT NULL, PASSWORD TEXT(100) NOT NULL)");
            System.out.println(System.nanoTime());
            for(int i =0 ;i < 10; i++)
            engine.runQuery("MAIN","INSERT INTO USER (USERNAME, PASSWORD) values (`ALI"+i+"`, `123"+i+"`)");
            System.out.println(System.nanoTime());
            InstructionExecutionResult result = engine.runQuery("MAIN", "SELECT * FROM USER");
            System.out.println(System.nanoTime());
            for (var row : result.getRows()) {

                System.out.println(
                        "ID: " + row.getValue("USER_ID")
                                + " | USERNAME: "
                                + row.getValue("USERNAME")
                );
            }
            
        } finally {
            engine.shutdown();
        }
        
    }
}
