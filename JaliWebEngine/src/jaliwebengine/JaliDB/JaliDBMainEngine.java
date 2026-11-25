package jaliwebengine.JaliDB;

import jaliwebengine.JaliDB.Templates.DataBaseTemplates;
import jaliwebengine.JaliUtils.*;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

public  class JaliDBMainEngine {

    private static DirectoryManager dbDir;
    public static ArrayList<DataBaseTemplates> allDataBasesMD;
    
    public static void Initiate() throws Exception
    {
        allDataBasesMD = new ArrayList<>();
        dbDir = new DirectoryManager(Paths.get("JaliDB"));
        dbDir.createInnerFile("JaliDB_Config.bin");
        dbDir.createInnerFile("JaliDB_dataBaseList.bin");
        initiateDBLoad();
    }
    
    public static void initiateDBLoad() throws Exception
    {
        List<String> lines = JaliDBMainEngine.getMainDir().getFile("JaliDB_dataBaseList.bin").FileReadAllLines();
        for(String line : lines)
            if(line.isBlank())
                JaliDBMainEngine.allDataBasesMD.add(new DataBaseTemplates(line.strip()));
    }
    
    public static DirectoryManager getMainDir()
    {
        return dbDir;
    }
    
    public static void createDataBase(String dbName) throws Exception
    {
        for(DataBaseTemplates t : allDataBasesMD)
            if(t.getDBName().equalsIgnoreCase(dbName)){
                throw new Exception("this dataBase already Exists");}
    
        
        allDataBasesMD.add(new DataBaseTemplates(dbName));
        JaliDBMainEngine.getMainDir().getFile("JaliDB_dataBaseList.bin").appendToFile(dbName+"\n");
    }
    
    
    public static void dropDataBase(String dbName) throws Exception
    {
        for(int i = 0; i < allDataBasesMD.size(); i++)
        {
            if(allDataBasesMD.get(i).getDBName().equalsIgnoreCase(dbName)){
                allDataBasesMD.get(i).dropDB();
                allDataBasesMD.remove(i);
                break;
            }
        }
        
        List<String> lines = JaliDBMainEngine.getMainDir().getFile("JaliDB_dataBaseList.bin").FileReadAllLines();
        
        {
        int i = 0;
            for(String line : lines)
            {
                if(line.equalsIgnoreCase(dbName))
                {
                    break;
                }
                i++;
            }
            JaliDBMainEngine.getMainDir().getFile("JaliDB_dataBaseList.bin").updateLineViaRewrite(i, "");
        }
    }
    
}
