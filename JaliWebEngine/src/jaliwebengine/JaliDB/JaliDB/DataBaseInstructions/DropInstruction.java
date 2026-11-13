package jaliwebengine.JaliDB.JaliDB.DataBaseInstructions;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.regex.Pattern;

public class DropInstruction {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    public static boolean DropInstructionFamily(String commandInp)
    {
        if (commandInp == null)
            return false;

        String lower = commandInp.toLowerCase(Locale.ROOT);
        int di = lower.indexOf("drop");
        if (di == -1) return false;

        String rest = commandInp.substring(di + "drop".length()).trim();
        if (!rest.toLowerCase(Locale.ROOT).startsWith("table"))
        {
            System.out.println("only DROP TABLE is supported by this instruction family");
            return true;
        }
        rest = rest.substring("table".length()).trim();

        if (rest.isEmpty())
        {
            System.out.println("missing table name");
            return true;
        }

        String tableName;
        String leftover;
        int sp = firstWhitespace(rest);
        if (sp == -1)
        {
            tableName = rest;
            leftover = "";
        }
        else
        {
            tableName = rest.substring(0, sp).trim();
            leftover = rest.substring(sp + 1).trim();
        }

        if (!leftover.isEmpty())
        {
            System.out.println("invalid parameter count");
            return true;
        }

        if (tableName.isEmpty() || !IDENTIFIER.matcher(tableName).matches())
        {
            System.out.println("invalid table name : " + tableName);
            return true;
        }

        Path tablesRoute = Paths.get("tablesFolder/" + tableName);
        Path propertiesFileRoute = Paths.get(tablesRoute.toString(), tableName + "_properties.txt");
        Path dataFileRoute = Paths.get(tablesRoute.toString(), tableName + "_data.txt");
        Path indexFileRoute = Paths.get(tablesRoute.toString(), tableName + "_primaryKeyIndex.txt");

        if (!Files.exists(tablesRoute))
        {
            System.out.println("table does not exist : " + tableName);
            return true;
        }

        try
        {
            Files.deleteIfExists(propertiesFileRoute);
            Files.deleteIfExists(dataFileRoute);
            Files.deleteIfExists(indexFileRoute);
            Files.delete(tablesRoute);
        }
        catch (DirectoryNotEmptyException ex)
        {
            System.out.println("table directory still contains unknown files and was not removed : " + tablesRoute);
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(tablesRoute))
            {
                for (Path p : stream)
                    System.out.println("  leftover : " + p.getFileName());
            }
            catch (IOException listEx)
            {
                System.out.println("could not list leftover files\n" + listEx.toString());
            }
            return true;
        }
        catch (IOException ex)
        {
            System.out.println("something went wrong during the HardDrive trying to delete files of the table selected for dropping\n"
                    + ex.toString());
            return true;
        }

        System.out.println("table successfully dropped");
        return true;
    }

    private static int firstWhitespace(String s)
    {
        for (int i = 0; i < s.length(); i++)
            if (Character.isWhitespace(s.charAt(i))) return i;
        return -1;
    }
}