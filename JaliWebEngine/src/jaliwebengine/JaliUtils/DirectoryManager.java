package jaliwebengine.JaliUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.LinkOption;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.Locale;

public class DirectoryManager {

    private final Path dirPath;

    private final HashMap<String, FileManager> innerFiles;
    private final HashMap<String, DirectoryManager> innerDirs;

    // ==========================================
    // CONSTRUCTOR
    // ==========================================

    public DirectoryManager(Path dirPath) throws Exception {

        this.dirPath = dirPath.toAbsolutePath().normalize();

        Files.createDirectories(this.dirPath);

        if (!Files.isDirectory(this.dirPath)) {
            throw new IOException("Given path is not a directory: " + dirPath);
        }

        innerFiles = new HashMap<>();
        innerDirs = new HashMap<>();

        loadContents();
    }

    // ==========================================
    // PATH MANAGEMENT
    // ==========================================

    public Path getPath() {
        return this.dirPath;
    }

    public String getDirectoryName() {
        return this.dirPath.getFileName().toString();
    }

    public boolean exists() {
        return Files.isDirectory(dirPath);
    }

    // ==========================================
    // FILE RETRIEVAL
    // ==========================================

    public synchronized FileManager getFile(String fileName) {

        return innerFiles.get(normalizeName(fileName));
    }

    public synchronized boolean hasFile(String fileName) {

        return innerFiles.containsKey(normalizeName(fileName));
    }

    // ==========================================
    // DIRECTORY RETRIEVAL
    // ==========================================

    public synchronized DirectoryManager getDir(String dirName) {

        return innerDirs.get(normalizeName(dirName));
    }

    public synchronized boolean hasDir(String dirName) {

        return innerDirs.containsKey(normalizeName(dirName));
    }

    // ==========================================
    // FILE CREATION
    // ==========================================

    public synchronized FileManager createInnerFile(String fileName)
            throws Exception {

        validateName(fileName);

        String key = normalizeName(fileName);

        if (innerDirs.containsKey(key)) {
            throw new IOException(
                    "A directory with this name already exists: " + fileName
            );
        }

        // Preserve the existing convention of lowercase file names.
        Path filePath = dirPath.resolve(key).normalize();

        validateChildPath(filePath);

        if (Files.exists(filePath) &&
                !Files.isRegularFile(filePath)) {

            throw new IOException(
                    "Path exists but is not a regular file: " + fileName
            );
        }

        if (!Files.exists(filePath)) {
            Files.createFile(filePath);
        }

        FileManager manager = new FileManager(filePath);

        innerFiles.put(key, manager);

        return manager;
    }

    // ==========================================
    // DIRECTORY CREATION
    // ==========================================

    public synchronized DirectoryManager createInnerDir(String dirName)
            throws Exception {

        validateName(dirName);

        String key = normalizeName(dirName);

        if (innerFiles.containsKey(key)) {
            throw new IOException(
                    "A file with this name already exists: " + dirName
            );
        }

        // Check whether a cached directory manager is still valid.
        DirectoryManager existing = innerDirs.get(key);

        if (existing != null) {

            if (existing.exists()) {
                return existing;
            }

            // The directory was deleted externally or through deleteDir().
            // Remove the stale manager from the cache.
            innerDirs.remove(key);
        }

        Path newDirPath = dirPath.resolve(dirName).normalize();

        validateChildPath(newDirPath);

        if (Files.exists(newDirPath)
                && !Files.isDirectory(newDirPath)) {

            throw new IOException(
                    "Path exists but is not a directory: " + dirName
            );
        }

        // Recreate the directory if it was previously deleted.
        Files.createDirectories(newDirPath);

        DirectoryManager manager =
                new DirectoryManager(newDirPath);

        innerDirs.put(key, manager);

        return manager;
    }

    // ==========================================
    // CONTENT LOADING
    // ==========================================

    private synchronized void loadContents() throws Exception {

        innerFiles.clear();
        innerDirs.clear();

        try (var paths = Files.list(dirPath)) {

            for (Path path : paths.toList()) {

                String name = path.getFileName()
                        .toString()
                        .toLowerCase(Locale.ROOT);

                if (Files.isSymbolicLink(path)) {
                    continue;
                }

                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {

                    DirectoryManager dir = new DirectoryManager(path);

                    innerDirs.put(name, dir);

                } else if (Files.isRegularFile(
                        path,
                        LinkOption.NOFOLLOW_LINKS)) {

                    FileManager file = new FileManager(path);

                    innerFiles.put(name, file);
                }
            }
        }
    }

    // Reload directory contents from the filesystem.
    public synchronized void refreshContents() throws Exception {

        loadContents();
    }

    // ==========================================
    // DIRECTORY DELETION
    // ==========================================

    public synchronized void deleteDir() throws IOException {

        if (!Files.exists(dirPath)) {
            return;
        }

        Files.walkFileTree(dirPath, new SimpleFileVisitor<Path>() {

            @Override
            public FileVisitResult visitFile(
                    Path file,
                    BasicFileAttributes attrs) throws IOException {

                Files.delete(file);

                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(
                    Path dir,
                    IOException exception) throws IOException {

                if (exception != null) {
                    throw exception;
                }

                Files.delete(dir);

                return FileVisitResult.CONTINUE;
            }
        });

        innerFiles.clear();
        innerDirs.clear();
    }

    // ==========================================
    // VALIDATION
    // ==========================================

    private static String normalizeName(String name) {

        return name.toLowerCase(Locale.ROOT);
    }

    private static void validateName(String name) {

        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(
                    "File or directory name cannot be empty"
            );
        }

        if (name.equals(".") || name.equals("..")) {
            throw new IllegalArgumentException(
                    "Invalid file or directory name"
            );
        }

        if (name.contains("/") || name.contains("\\")) {
            throw new IllegalArgumentException(
                    "File or directory name cannot contain path separators"
            );
        }
    }

    private void validateChildPath(Path childPath) throws IOException {

        if (!childPath.getParent().equals(dirPath)) {
            throw new IOException(
                    "Cannot create files or directories outside the parent directory"
            );
        }
    }
}