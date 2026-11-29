package android.util;
import java.io.*;
import java.nio.file.*;
/** Host-side file double. Android implementation still needs device fault testing. */
public class AtomicFile {
    private final File file;
    public AtomicFile(File f) { file = f; }
    public File getBaseFile() { return file; }
    public FileOutputStream startWrite() throws IOException { return new FileOutputStream(file + ".new"); }
    public void finishWrite(FileOutputStream out) throws IOException {
        out.getFD().sync(); out.close();
        Files.move(new File(file + ".new").toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
    public void failWrite(FileOutputStream out) throws IOException { out.close(); new File(file + ".new").delete(); }
    public byte[] readFully() throws IOException { return Files.readAllBytes(file.toPath()); }
    public void delete() { file.delete(); new File(file + ".new").delete(); }
}
