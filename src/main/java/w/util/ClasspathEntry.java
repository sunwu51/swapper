package w.util;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Ordered script classpath shared by the agent and the optional K2 plugin. */
public final class ClasspathEntry {
    public enum Kind { FILE, DIRECTORY_IN_JAR, NESTED_JAR }
    public final Path file;
    public final Kind kind;
    public final String entry;

    public ClasspathEntry(Path file, Kind kind, String entry) {
        this.file = file.toAbsolutePath().normalize();
        this.kind = kind;
        this.entry = entry;
    }

    @Override public boolean equals(Object obj) {
        if (!(obj instanceof ClasspathEntry)) return false;
        ClasspathEntry other = (ClasspathEntry) obj;
        return file.equals(other.file) && kind == other.kind && entry.equals(other.entry);
    }

    @Override public int hashCode() { return Objects.hash(file, kind, entry); }

    public static void write(Path path, Collection<ClasspathEntry> roots) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
            out.writeUTF("swapper-classpath-v1");
            out.writeInt(roots.size());
            for (ClasspathEntry root : roots) {
                out.writeUTF(root.file.toString());
                out.writeUTF(root.kind.name());
                out.writeUTF(root.entry);
            }
        }
    }

    public static List<ClasspathEntry> read(Path path) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (!"swapper-classpath-v1".equals(in.readUTF())) throw new IOException("Unsupported classpath format");
            List<ClasspathEntry> roots = new ArrayList<>();
            for (int count = in.readInt(); count > 0; count--) {
                roots.add(new ClasspathEntry(Paths.get(in.readUTF()), Kind.valueOf(in.readUTF()), in.readUTF()));
            }
            return roots;
        }
    }
}
