import java.io.*;
import java.nio.file.*;
import static java.nio.file.StandardCopyOption.*;

public class Probe {
    interface Op { void run() throws Exception; }
    static void report(String name, Op op) {
        try { op.run(); System.out.println("::notice::" + name + ": ok"); }
        catch (Exception e) { System.out.println("::notice::" + name + ": " + e.getClass().getSimpleName()); }
    }
    static Path file(String text) throws IOException {
        Path p = Files.createTempFile("probe", ".dat"); Files.writeString(p, text); return p;
    }
    public static void main(String[] args) throws Exception {
        report("replace a file open in FileInputStream", () -> {
            Path target = file("old"), next = file("new");
            try (InputStream in = new FileInputStream(target.toFile())) { Files.move(next, target, ATOMIC_MOVE, REPLACE_EXISTING); }
        });
        report("replace a file open in Files.newInputStream", () -> {
            Path target = file("old"), next = file("new");
            try (InputStream in = Files.newInputStream(target)) { Files.move(next, target, ATOMIC_MOVE, REPLACE_EXISTING); }
        });
        report("delete a file open in FileOutputStream", () -> {
            Path target = file("old");
            try (OutputStream out = new FileOutputStream(target.toFile(), true)) {
                if (!target.toFile().delete()) throw new IOException("kept");
            }
        });
        report("delete a file open in FileInputStream", () -> {
            Path target = file("old");
            try (InputStream in = new FileInputStream(target.toFile())) {
                if (!target.toFile().delete()) throw new IOException("kept");
            }
        });
    }
}
