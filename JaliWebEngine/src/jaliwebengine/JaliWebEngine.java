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
            
            InstructionExecutionResult result =
                    engine.runQuery(
                            "JALIDB_STRESS",
                            "UPDATE BENCH_TABLE_001 SET SCORE = 889 WHERE VALUE_NUM = 82"
                    );

            if (!result.isSuccessful()) {
                throw new AssertionError(result.getMessage());
            }
            
        } finally {
            engine.shutdown();
        }
        
    }
}
