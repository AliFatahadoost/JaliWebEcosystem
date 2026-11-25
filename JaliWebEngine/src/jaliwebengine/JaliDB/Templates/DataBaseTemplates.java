package jaliwebengine.JaliDB.Templates;

import jaliwebengine.JaliDB.JaliDBMainEngine;
import jaliwebengine.JaliUtils.*;
import java.util.ArrayList;
import java.util.List;

public class DataBaseTemplates {
    
    
    
    String DataBaseName;
    DirectoryManager DataBaseDir;
    ArrayList<TableTemplates> tables;
    
    public DataBaseTemplates(String DataBaseName) throws Exception
    {
        this.DataBaseName = DataBaseName;
        this.tables = new ArrayList<>();
        
        this.DataBaseDir = JaliDBMainEngine.getMainDir().createInnerDir(DataBaseName);
        DataBaseDir.createInnerFile("tableList.bin");
    }
    
    public void dropDB() throws Exception{this.DataBaseDir.deleteDir();}
    public String getDBName(){return this.DataBaseName;}
}
