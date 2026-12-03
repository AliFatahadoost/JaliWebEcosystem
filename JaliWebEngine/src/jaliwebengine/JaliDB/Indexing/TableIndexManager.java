package jaliwebengine.JaliDB.Indexing;

import jaliwebengine.JaliUtils.DirectoryManager;
import jaliwebengine.JaliUtils.FileManager;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class TableIndexManager {

    private static final int METADATA_MAGIC = 0x4A54494D;
    private static final int METADATA_VERSION = 1;

    private static final String INDEX_DIRECTORY = "indexes";
    private static final String METADATA_FILE = "index-metadata.bin";

    private static final int MAX_INDEX_COUNT = 100000;
    private static final int MAX_NAME_LENGTH = 1024;

    private static final byte TYPE_BTREE = 1;
    private static final byte TYPE_HASH = 2;

    public enum IndexType {
        BTREE,
        HASH
    }

    private static final class ManagedIndex {

        private final String name;
        private final IndexType type;
        private final boolean unique;
        private final IndexManager.Index index;
        private final IndexFileManager fileManager;

        private ManagedIndex(
                String name,
                IndexType type,
                boolean unique,
                IndexManager.Index index,
                IndexFileManager fileManager
        ) {
            this.name = name;
            this.type = type;
            this.unique = unique;
            this.index = index;
            this.fileManager = fileManager;
        }
    }

    private final DirectoryManager tableDirectory;
    private final DirectoryManager indexDirectory;
    private final FileManager metadataFile;
    private final IndexManager indexManager;
    private final Map<String, ManagedIndex> indexes;

    public TableIndexManager(
            DirectoryManager tableDirectory
    ) throws Exception {

        if (tableDirectory == null) {
            throw new IllegalArgumentException(
                    "Table directory cannot be null."
            );
        }

        this.tableDirectory = tableDirectory;

        DirectoryManager existingDirectory =
                tableDirectory.getDir(INDEX_DIRECTORY);

        if (existingDirectory == null) {
            this.indexDirectory =
                    tableDirectory.createInnerDir(INDEX_DIRECTORY);
        } else {
            this.indexDirectory = existingDirectory;
        }

        this.metadataFile =
                indexDirectory.createInnerFile(METADATA_FILE);

        this.indexManager = new IndexManager();
        this.indexes = new java.util.LinkedHashMap<>();

        loadIndexes();
    }

    public synchronized IndexManager.Index createBTreeIndex(
            String indexName,
            boolean unique
    ) throws Exception {

        return createIndex(
                indexName,
                IndexType.BTREE,
                unique
        );
    }

    public synchronized IndexManager.Index createHashIndex(
            String indexName,
            boolean unique
    ) throws Exception {

        return createIndex(
                indexName,
                IndexType.HASH,
                unique
        );
    }

    private synchronized IndexManager.Index createIndex(
            String indexName,
            IndexType type,
            boolean unique
    ) throws Exception {

        validateIndexName(indexName);

        if (type == null) {
            throw new IllegalArgumentException(
                    "Index type cannot be null."
            );
        }

        String normalizedName = normalizeName(indexName);

        if (indexes.containsKey(normalizedName)) {
            throw new IllegalArgumentException(
                    "Index already exists: " + indexName
            );
        }

        IndexManager.Index index;

        switch (type) {

            case BTREE:
                index = new BTreeIndex(unique);
                break;

            case HASH:
                index = new HashIndex(unique);
                break;

            default:
                throw new IllegalArgumentException(
                        "Unsupported index type."
                );
        }

        String fileName = generateIndexFileName(indexName);

        FileManager logFile =
                indexDirectory.createInnerFile(fileName);

        IndexFileManager persistentManager =
                new IndexFileManager(logFile, index);

        ManagedIndex managedIndex = new ManagedIndex(
                indexName,
                type,
                unique,
                index,
                persistentManager
        );

        indexes.put(normalizedName, managedIndex);

        try {

            indexManager.registerIndex(
                    indexName,
                    index
            );

            saveMetadata();

        } catch (Exception exception) {

            indexes.remove(normalizedName);
            indexManager.unregisterIndex(indexName);

            throw exception;
        }

        return index;
    }

    public synchronized IndexManager.Index getIndex(
            String indexName
    ) {

        ManagedIndex managedIndex =
                indexes.get(normalizeName(indexName));

        return managedIndex == null
                ? null
                : managedIndex.index;
    }

    public synchronized IndexFileManager getIndexFileManager(
            String indexName
    ) {

        ManagedIndex managedIndex =
                indexes.get(normalizeName(indexName));

        return managedIndex == null
                ? null
                : managedIndex.fileManager;
    }

    public synchronized IndexType getIndexType(
            String indexName
    ) {

        ManagedIndex managedIndex =
                indexes.get(normalizeName(indexName));

        return managedIndex == null
                ? null
                : managedIndex.type;
    }

    public synchronized boolean hasIndex(
            String indexName
    ) {

        return indexes.containsKey(
                normalizeName(indexName)
        );
    }

    public synchronized void insert(
            String indexName,
            String key,
            long recordId
    ) throws IOException {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        managedIndex.fileManager.insert(
                key,
                recordId
        );
    }

    /*
     * Inserts multiple associations with one persistent batch.
     */
    public synchronized void insertBatch(
            String indexName,
            List<Map.Entry<String, Long>> entries
    ) throws IOException {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        managedIndex.fileManager.insertBatch(entries);
    }

    public synchronized void remove(
            String indexName,
            String key,
            long recordId
    ) throws IOException {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        managedIndex.fileManager.remove(
                key,
                recordId
        );
    }

    /*
     * Removes multiple associations with one persistent batch.
     */
    public synchronized void removeBatch(
            String indexName,
            List<Map.Entry<String, Long>> entries
    ) throws IOException {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        managedIndex.fileManager.removeBatch(entries);
    }

    public synchronized Set<Long> search(
            String indexName,
            String key
    ) {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        return managedIndex.index.search(key);
    }

    public synchronized Set<Long> rangeSearch(
            String indexName,
            String lowerBound,
            boolean includeLower,
            String upperBound,
            boolean includeUpper
    ) {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        return managedIndex.index.rangeSearch(
                lowerBound,
                includeLower,
                upperBound,
                includeUpper
        );
    }

    public synchronized void clearIndex(
            String indexName
    ) throws IOException {

        ManagedIndex managedIndex =
                requireIndex(indexName);

        managedIndex.fileManager.clear();
    }

    public synchronized void dropIndex(
            String indexName
    ) throws Exception {

        String normalizedName = normalizeName(indexName);

        ManagedIndex managedIndex =
                indexes.get(normalizedName);

        if (managedIndex == null) {
            throw new IllegalArgumentException(
                    "Index does not exist: " + indexName
            );
        }

        FileManager logFile =
                indexDirectory.getFile(
                        generateIndexFileName(managedIndex.name)
                );

        if (logFile != null) {
            logFile.deleteFile();
        }

        indexes.remove(normalizedName);

        indexManager.unregisterIndex(
                managedIndex.name
        );

        saveMetadata();
    }

    public synchronized int getIndexCount() {
        return indexes.size();
    }

    public synchronized List<String> getIndexNames() {

        List<String> names = new ArrayList<>();

        for (ManagedIndex index : indexes.values()) {
            names.add(index.name);
        }

        return Collections.unmodifiableList(names);
    }

    public synchronized long getIndexSize(
            String indexName
    ) {

        return requireIndex(indexName).index.size();
    }

    public synchronized boolean isUnique(
            String indexName
    ) {

        return requireIndex(indexName).unique;
    }

    public IndexManager getIndexManager() {
        return indexManager;
    }

    public DirectoryManager getTableDirectory() {
        return tableDirectory;
    }

    public DirectoryManager getIndexDirectory() {
        return indexDirectory;
    }

    private synchronized void loadIndexes() throws Exception {

        byte[] metadata = metadataFile.readAllBytes();

        if (metadata.length == 0) {
            return;
        }

        try (
                DataInputStream input = new DataInputStream(
                        new ByteArrayInputStream(metadata)
                )
        ) {

            int magic = input.readInt();
            int version = input.readInt();

            if (magic != METADATA_MAGIC) {
                throw new IOException(
                        "Invalid index metadata file."
                );
            }

            if (version != METADATA_VERSION) {
                throw new IOException(
                        "Unsupported index metadata version: "
                                + version
                );
            }

            int indexCount = input.readInt();

            if (indexCount < 0 || indexCount > MAX_INDEX_COUNT) {
                throw new IOException(
                        "Invalid index count in metadata."
                );
            }

            for (int i = 0; i < indexCount; i++) {

                int nameLength = input.readInt();

                if (nameLength <= 0
                        || nameLength > MAX_NAME_LENGTH) {

                    throw new IOException(
                            "Invalid index name length."
                    );
                }

                byte[] nameBytes = new byte[nameLength];

                input.readFully(nameBytes);

                String name = new String(
                        nameBytes,
                        StandardCharsets.UTF_8
                );

                validateIndexName(name);

                byte typeByte = input.readByte();
                boolean unique = input.readBoolean();

                IndexType type;

                if (typeByte == TYPE_BTREE) {
                    type = IndexType.BTREE;
                } else if (typeByte == TYPE_HASH) {
                    type = IndexType.HASH;
                } else {
                    throw new IOException(
                            "Unknown index type in metadata."
                    );
                }

                String normalizedName = normalizeName(name);

                if (indexes.containsKey(normalizedName)) {
                    throw new IOException(
                            "Duplicate index definition: " + name
                    );
                }

                IndexManager.Index index;

                if (type == IndexType.BTREE) {
                    index = new BTreeIndex(unique);
                } else {
                    index = new HashIndex(unique);
                }

                FileManager logFile =
                        indexDirectory.createInnerFile(
                                generateIndexFileName(name)
                        );

                IndexFileManager persistentManager =
                        new IndexFileManager(logFile, index);

                ManagedIndex managedIndex = new ManagedIndex(
                        name,
                        type,
                        unique,
                        index,
                        persistentManager
                );

                indexes.put(
                        normalizedName,
                        managedIndex
                );

                indexManager.registerIndex(
                        name,
                        index
                );
            }

            if (input.available() != 0) {
                throw new IOException(
                        "Unexpected trailing data in index metadata."
                );
            }

        } catch (EOFException exception) {

            throw new IOException(
                    "Index metadata file is incomplete.",
                    exception
            );
        }
    }

    private synchronized void saveMetadata() throws IOException {

        ByteArrayOutputStream byteOutput =
                new ByteArrayOutputStream();

        try (
                DataOutputStream output =
                        new DataOutputStream(byteOutput)
        ) {

            output.writeInt(METADATA_MAGIC);
            output.writeInt(METADATA_VERSION);
            output.writeInt(indexes.size());

            for (ManagedIndex index : indexes.values()) {

                byte[] nameBytes =
                        index.name.getBytes(StandardCharsets.UTF_8);

                output.writeInt(nameBytes.length);
                output.write(nameBytes);

                if (index.type == IndexType.BTREE) {
                    output.writeByte(TYPE_BTREE);
                } else {
                    output.writeByte(TYPE_HASH);
                }

                output.writeBoolean(index.unique);
            }
        }

        metadataFile.overwriteAll(
                byteOutput.toByteArray()
        );

        metadataFile.force(true);
    }

    private String generateIndexFileName(
            String indexName
    ) {

        String normalizedName = normalizeName(indexName);

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    normalizedName.getBytes(StandardCharsets.UTF_8)
            );

            StringBuilder result = new StringBuilder();

            for (byte value : hash) {

                result.append(
                        String.format(
                                Locale.ROOT,
                                "%02x",
                                value & 0xFF
                        )
                );
            }

            return "idx-" + result + ".log";

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(
                    "SHA-256 is not available.",
                    exception
            );
        }
    }

    private ManagedIndex requireIndex(
            String indexName
    ) {

        if (indexName == null || indexName.isBlank()) {
            throw new IllegalArgumentException(
                    "Index name cannot be blank."
            );
        }

        ManagedIndex managedIndex =
                indexes.get(normalizeName(indexName));

        if (managedIndex == null) {
            throw new IllegalArgumentException(
                    "Index does not exist: " + indexName
            );
        }

        return managedIndex;
    }

    private void validateIndexName(
            String indexName
    ) {

        if (indexName == null || indexName.isBlank()) {
            throw new IllegalArgumentException(
                    "Index name cannot be blank."
            );
        }

        if (indexName.getBytes(StandardCharsets.UTF_8).length
                > MAX_NAME_LENGTH) {

            throw new IllegalArgumentException(
                    "Index name is too long."
            );
        }
    }

    private String normalizeName(
            String indexName
    ) {

        if (indexName == null) {
            throw new IllegalArgumentException(
                    "Index name cannot be null."
            );
        }

        return indexName.toLowerCase(Locale.ROOT);
    }
}