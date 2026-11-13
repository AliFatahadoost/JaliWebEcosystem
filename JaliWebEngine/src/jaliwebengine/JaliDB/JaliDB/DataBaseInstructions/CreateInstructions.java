package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;

public class CreateInstructions {
    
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
    
    public static boolean CreateInstructionFamily(String commandInp)
    {
        String lower = commandInp.toLowerCase();
    int ci = lower.indexOf("create");
    if (ci == -1) return false;

    String rest = commandInp.substring(ci + "create".length()).trim();
    if (rest.toLowerCase().startsWith("table")) {
        rest = rest.substring("table".length()).trim();
    }

    int sp = rest.indexOf(' ');
    if (sp == -1) { System.out.println("missing table name"); return true; }
    String tableName = rest.substring(0, sp);
    rest = rest.substring(sp + 1).trim();

    ArrayList<tableColumn> tableColumns = new ArrayList<>();

    for (String colDef : rest.split(",")) {
        String[] parts = colDef.trim().split("\\s+");
        if (parts.length < 2) {
            System.out.println("a column was passed without variable type: " + colDef);
            return true;
        }

        tableColumn col = new tableColumn();
        col.name = parts[0];
        col.variableType = parts[1];

        boolean validType = false;
        for (VariableTypes t : VariableTypes.values())
            if (t.isItMyType(col.variableType)) validType = true;
        if (!validType) {
            System.out.println("invalid Type : " + col.variableType);
            return true;
        }

        String props = String.join(" ", java.util.Arrays.copyOfRange(parts, 2, parts.length));
        if (!props.isEmpty()) {
            boolean any = false;
            for (PropertiesTypes t : PropertiesTypes.values())
                if (t.doesItHaveMe(props)) { col.properties.add(t.getName()); any = true; }
            if (!any) {
                System.out.println("None of the properties given were Valid.");
                return true;
            }
        }
        tableColumns.add(col);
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

                String content = "";

                for(int i = 0; i < tableColumns.size(); i++)
                {
                    content = content + "column::" + (i) + ";name::"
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
}
