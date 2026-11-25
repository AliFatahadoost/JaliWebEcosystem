package jaliwebengine.JaliUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;

public class DirectoryManager {
    
    private Path dirPath;
    
    private HashMap<String, FileManager> innerFiles;
    private HashMap<String, DirectoryManager> innerDirs;
    
    public DirectoryManager(Path dirPath) throws Exception
    {
        this.dirPath = dirPath;
        Files.createDirectories(this.dirPath);
        innerFiles = new HashMap<>();
        innerDirs = new HashMap<>();
        loadContents();
    }
    
    public void deleteDir() throws Exception
    {
        for(FileManager f : innerFiles.values())
            f.deleteFile();
        for(DirectoryManager f : innerDirs.values())
            f.deleteDir();
        Files.delete(dirPath);
    }
    
    public FileManager getFile(String fileName)
    {
        return this.innerFiles.get(fileName.toLowerCase());
    }
    
    public DirectoryManager getDir(String DirName)
    {
        return this.innerDirs.get(DirName.toLowerCase());
    }
    
    public FileManager createInnerFile(String fileName) throws Exception
    {
        Path file = Paths.get(dirPath.toString(), fileName.toLowerCase());
        if(!Files.exists(file))   
            Files.createFile(file);
        FileManager n = new FileManager(file);
        this.innerFiles.put(fileName.toLowerCase(), n);
        return n;
    }
    
    public DirectoryManager createInnerDir(String dirName) throws Exception
    {
        Path dir = Paths.get(dirPath.toString() + "/" + dirName);
        if(!Files.exists(dir))
            Files.createDirectories(dir);
        DirectoryManager n = new DirectoryManager(dir);
        this.innerDirs.put(dirName, n);
        return n;
    }
    
    private void loadContents() throws Exception
    {
        try (var paths = Files.list(dirPath))
        {
            for (Path path : paths.toList())
            {
                String name = path.getFileName().toString().toLowerCase();

                if (Files.isDirectory(path))
                {
                    DirectoryManager dir = new DirectoryManager(path);
                    innerDirs.put(name, dir);
                }
                else if (Files.isRegularFile(path))
                {
                    FileManager file = new FileManager(path);
                    innerFiles.put(name, file);
                }
            }
        }
    }
    
    public Path getPath()
    {
        return this.dirPath;
    }
    
    
}
