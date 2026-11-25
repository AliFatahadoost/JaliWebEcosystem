package jaliwebengine;

import jaliwebengine.JaliDB.JaliDBMainEngine;

public class JaliWebEngine {
    public static void main(String[] args) throws Exception {
        
        JaliDBMainEngine.Initiate();
        JaliDBMainEngine.createDataBase("Master");
        

        
    }
}
