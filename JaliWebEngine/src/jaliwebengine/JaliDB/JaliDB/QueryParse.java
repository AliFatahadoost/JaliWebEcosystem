package jaliwebengine.JaliDB.JaliDB;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;

public class QueryParse {
    
    public static boolean InstructionDistrobuter(String command)
    {
        boolean commandFound = false;
        ArrayList<String> instructionList = new ArrayList<>();
        for (String token : command.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                instructionList.add(token);
            }
        }
        commandFound = createInstructionFamily(instructionList) || commandFound;
        commandFound = dropInstructionFamily(instructionList) || commandFound;
        return commandFound;
    }
    
    private static class tableColumn
    {
    
        public String name;
        public String variableType;
        public ArrayList<String> properties;
        
        public tableColumn()
        {
            properties = new ArrayList<>();
        }
    }
    
    public static boolean createInstructionFamily(ArrayList<String> iL)
    {
        if(iL.get(0).equals("create"))
        {
            if(iL.size() > 5 && iL.get(1).equals("table")) //this is table creation
            {
                String tableName = iL.get(2);
                tableColumn idColumn = new tableColumn();
                idColumn.name = tableName + "_ID";
                idColumn.variableType = "int";
                idColumn.properties.add("notnull");
                idColumn.properties.add("incrementing");
                idColumn.properties.add("unique");
                ArrayList<tableColumn> tableColumns = new ArrayList<>();
                
                byte tempSwitch = 1;
                for (int i = 3; i < iL.size(); i++)
                {
                    if (tempSwitch == 1)
                    {
                        if (i + 1 >= iL.size()) {
                            System.out.println("column " + iL.get(i) + " is missing a type");
                            return true;
                        }
                        tableColumn col = new tableColumn();
                        col.name = iL.get(i);
                        col.variableType = iL.get(i + 1);
                        tableColumns.add(col);          
                        i += 1;                         
                        tempSwitch = 0;
                    }
                    else
                    {
                        String token = iL.get(i);
                        boolean endOfColumn = token.endsWith(",");
                        if (endOfColumn) {
                            token = token.substring(0, token.length() - 1);  
                        }
                        tableColumns.get(tableColumns.size() - 1).properties.add(token);
                        if (endOfColumn) {
                            tempSwitch = 1;
                        }
                    }
                }
                
                
                
                try
                {
                    Path tablesRoute = Paths.get("tablesFolder/" + tableName);
                    Path propertiesFileRoute = Paths.get(tablesRoute.toString(), tableName + "_properties.txt");
                    Path dataFileRoute = Paths.get(tablesRoute.toString(), tableName + "_data.txt");
                    Path indexFileRoute = Paths.get(tablesRoute.toString(), tableName + "_primaryKeyIndex.txt");
                    
                    if(Files.exists(tablesRoute) && Files.exists(tablesRoute) &&
                       Files.exists(tablesRoute) && Files.exists(tablesRoute))
                    {
                        System.out.println("table already Exists please first get rid of the old one if you are trying to recreate it");
                        return true;
                    }
                    
                    Files.createDirectories(tablesRoute);
                    Files.createFile(propertiesFileRoute);
                    Files.createFile(dataFileRoute);
                    Files.createFile(indexFileRoute);
                    
                    String content = "column::0;name::" + idColumn.name +";variableType::"+idColumn.variableType+";properties::[";
                    for(String propertie : idColumn.properties)
                    {
                        content = content + propertie +",";
                    }
                    content = content.substring(0, content.length()-1);
                    content = content + "];\n";
                    
                    for(int i = 0; i < tableColumns.size(); i++)
                    {
                        content = content + "column::" + (i + 1) + ";name::"
                                + tableColumns.get(i).name +";variableType::"+tableColumns.get(i).variableType+";properties::[";
                        for(String propertie : tableColumns.get(i).properties)
                        {
                            content = content + propertie +",";
                        }
                        content = content.substring(0, content.length()-1);
                        content = content + "];\n";
                    }
                    
                    Files.write(propertiesFileRoute, content.getBytes());
                }
                catch(IOException e)
                {
                
                    System.out.println("something went wrong during the HardDrive Save within CreateInstuctionFamily for creating a table\n"
                                       +e.toString());
                    try{
                    Path tablesRoute = Paths.get("tablesFolder/" + tableName);
                    Path propertiesFileRoute = Paths.get(tablesRoute.toString(), tableName + "_properties.txt");
                    Path dataFileRoute = Paths.get(tablesRoute.toString(), tableName + "_data.txt");
                    Path indexFileRoute = Paths.get(tablesRoute.toString(), tableName + "_primaryKeyIndex.txt");
                    
                    Files.deleteIfExists(propertiesFileRoute); 
                    Files.deleteIfExists(dataFileRoute); 
                    Files.deleteIfExists(indexFileRoute);     
                    Files.delete(tablesRoute);
                    }
                    catch(IOException ex)
                    {
                        System.out.println("something went wrong during the HardDrive Failiur recovery trying to delete corrupted files within CreateInstuctionFamily for creating a table\n"
                                       +e.toString());
                    }
                }
                System.out.println("table successfully created");
                return true;
            }
            else if(iL.get(1).equals("table"))
            {
                System.out.println("insufficent parameter count");
            }
            return true;
        }
        return false;
    }
    
    public static boolean dropInstructionFamily(ArrayList<String> iL)
    {
        if(iL.get(0).equals("drop"))
        {
            if(iL.size() == 3 && iL.get(1).equals("table")) //this is table creation
            {
            String tableName = iL.get(2);

                try{
                Path tablesRoute = Paths.get("tablesFolder/" + tableName);
                Path propertiesFileRoute = Paths.get(tablesRoute.toString(), tableName + "_properties.txt");
                Path dataFileRoute = Paths.get(tablesRoute.toString(), tableName + "_data.txt");
                Path indexFileRoute = Paths.get(tablesRoute.toString(), tableName + "_primaryKeyIndex.txt");

                Files.deleteIfExists(propertiesFileRoute); 
                Files.deleteIfExists(dataFileRoute); 
                Files.deleteIfExists(indexFileRoute);     
                Files.delete(tablesRoute);
                }
                catch(IOException ex)
                {
                    System.out.println("something went wrong during the HardDrive trying to delete files of the table selected for dropping\n"
                                   +ex.toString());
                }
                System.out.println("table successfully dropped");
            }
            else if(iL.get(1).equals("table"))
            {
                System.out.println("invalid parameter count");
            }
            return true;
        }
        return false;
    }
}
