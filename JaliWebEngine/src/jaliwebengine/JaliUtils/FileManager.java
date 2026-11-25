package jaliwebengine.JaliUtils;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public class FileManager {
    
    private Path filePath;
    
    public FileManager(Path filePath)
    {
        this.filePath = filePath;
    }
    
    public List<String> FileReadAllLines() throws Exception
    {
        return Files.readAllLines(this.filePath);
    }
    
    public void deleteFile() throws Exception
    {
        Files.delete(filePath);
    }
    
    public void overWriteFile(int startByte, String data) throws Exception
    {
        try(FileChannel channel = FileChannel.open(this.filePath ,StandardOpenOption.CREATE, StandardOpenOption.WRITE))
        {
            ByteBuffer buffer = StandardCharsets.UTF_8.encode(data);
            long position = startByte;

            while (buffer.hasRemaining()) {
                int written = channel.write(buffer, position);

                if (written == 0) {
                    throw new Exception("Write made no progress");
                }

                position += written;
            }
        }
    }
    
    public String readSpecificData(int startingByte, int dataLength) throws Exception
    {
        String result = "";
        try(FileChannel channel = FileChannel.open(this.filePath, StandardOpenOption.READ))
        {
            ByteBuffer buffer = ByteBuffer.allocate(dataLength);
            channel.read(buffer, startingByte);
            buffer.flip();
            
            result = StandardCharsets.UTF_8.decode(buffer).toString();
        }
        return result;
    }
    
    public void appendToFile(String data) throws Exception
    {
        try(FileChannel channel = FileChannel.open(this.filePath ,StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND))
        {
            ByteBuffer buffer = StandardCharsets.UTF_8.encode(data);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
        }
    }
    
    public Path getPath(){return this.filePath;}
    
    public void updateLineViaRewrite(int lineNumber, String newLine) throws Exception
    {
     
        List<String> lines = this.FileReadAllLines();
        
        try(FileChannel channel = FileChannel.open(this.filePath ,StandardOpenOption.CREATE, StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING))
        {
            ByteBuffer buffer;
            for(int i = 0; i<lines.size(); i++){
                if(i!=lineNumber)
                {
                    buffer = StandardCharsets.UTF_8.encode(lines.get(i)+"\n");
                }
                else
                {
                    if(!newLine.isEmpty())
                        buffer = StandardCharsets.UTF_8.encode(newLine+"\n");
                    else
                        continue;
                }
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
            }
        }
    }
}
