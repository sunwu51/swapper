package w.util;

import java.io.*;
import java.nio.file.*;
import java.util.*;

import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys;
import org.jetbrains.kotlin.cli.jvm.config.VirtualJvmClasspathRoot;
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.com.intellij.openapi.vfs.DeprecatedVirtualFileSystem;
import org.jetbrains.kotlin.com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.kotlin.load.kotlin.LibraryContainerAwareVirtualFile;

import org.jetbrains.kotlin.cli.jvm.config.JvmClasspathRoot;

/** Runs only in the compiler process. Never load application classes here. */
public final class ClasspathPlugin extends CompilerPluginRegistrar {
    @Override public String getPluginId() { return "w.swapper.classpath"; }
    @Override public boolean getSupportsK2() { return true; }

    @Override public void registerExtensions(ExtensionStorage storage, CompilerConfiguration config) {
        ArchiveFs fs = new ArchiveFs();
        Map<Path, Map<String, ZipIndex.Entry>> archives = new HashMap<>();
        try {
            Path descriptor = Paths.get(System.getProperty("swapper.compiler.roots"));
            for (ClasspathEntry root : ClasspathEntry.read(descriptor)) {
                if (root.kind == ClasspathEntry.Kind.FILE) {
                    config.add(CLIConfigurationKeys.CONTENT_ROOTS, new JvmClasspathRoot(root.file.toFile(), false));
                    continue;
                }
                Map<String, ZipIndex.Entry> entries = archives.get(root.file);
                if (entries == null) {
                    RandomAccessFile file = new RandomAccessFile(root.file.toFile(), "r");
                    storage.registerDisposable(() -> {
                        try { file.close(); } catch (IOException e) { throw new UncheckedIOException(e); }
                    });
                    entries = new ZipIndex(file).entries(name -> true);
                    archives.put(root.file, entries);
                }
                String path = root.file.toString().replace(File.separatorChar, '/') + "!/" + root.entry;
                Node node;
                if (root.kind == ClasspathEntry.Kind.NESTED_JAR) {
                    ZipIndex.Entry jar = entries.get(root.entry);
                    if (jar == null) throw new IOException("Missing nested JAR " + path);
                    node = fs.root(path + "!/");
                    jar.nestedJar(path).entries(name -> true).forEach(node::put);
                } else {
                    node = fs.root(path);
                    for (Map.Entry<String, ZipIndex.Entry> item : entries.entrySet()) {
                        if (item.getKey().startsWith(root.entry)) {
                            node.put(item.getKey().substring(root.entry.length()), item.getValue());
                        }
                    }
                }
                config.add(CLIConfigurationKeys.CONTENT_ROOTS, new VirtualJvmClasspathRoot(node));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class ArchiveFs extends DeprecatedVirtualFileSystem {
        final Map<String,Node> roots = new LinkedHashMap<>();
        Node root(String prefix) {
            Node root = new Node(this, null, prefix, null);
            roots.put(prefix, root);
            return root;
        }
        @Override public String getProtocol() { return "jar"; }
        @Override public VirtualFile findFileByPath(String path) {
            for (Map.Entry<String, Node> entry : roots.entrySet()) {
                String prefix = entry.getKey();
                if (path.startsWith(prefix)) {
                    String relative = path.substring(prefix.length());
                    return relative.isEmpty() ? entry.getValue() : entry.getValue().findFileByRelativePath(relative);
                }
            }
            return null;
        }
        @Override public void refresh(boolean asynchronous) {}
        @Override public VirtualFile refreshAndFindFileByPath(String path) { return findFileByPath(path); }
    }

    private static final class Node extends VirtualFile implements LibraryContainerAwareVirtualFile {
        final ArchiveFs fs;
        final Node parent;
        final String name;
        final ZipIndex.Entry data;
        final Map<String,Node> nodes;
        final Path container;
        Node(ArchiveFs fs, Node parent, String name, ZipIndex.Entry data) {
            this.fs=fs;
            this.parent=parent;
            this.name=name;
            this.data=data;
            nodes = data == null ? new LinkedHashMap<>() : Collections.emptyMap();
            container = parent == null ? Paths.get(name) : parent.container;
        }
        void put(String relative, ZipIndex.Entry value) {
            Node dir = this;
            int start = 0;
            for (int end; (end = relative.indexOf('/',start)) >= 0; start=end+1) {
                Node p = dir;
                dir = dir.nodes.computeIfAbsent(relative.substring(start,end), n -> new Node(fs,p,n,null));
            }
            String last=relative.substring(start);
            dir.nodes.put(last, new Node(fs,dir,last,value));
        }
        @Override public VirtualFile findChild(String n) { return nodes.get(n); }
        @Override public VirtualFile[] getChildren() { return nodes.values().toArray(EMPTY_ARRAY); }
        @Override public Node getParent() { return parent; }
        @Override public ArchiveFs getFileSystem() { return fs; }
        @Override public String getName() { return parent==null ? container.getFileName().toString() : name; }
        @Override public String getPath() {
            return parent==null ? name : parent.getPath() + (parent.parent==null ? "" : "/") + name;
        }
        @Override public Path toNioPath() { return parent==null ? container : Paths.get(getPath()); }
        @Override public Path getContainingLibraryPath() { return container; }
        @Override public boolean isWritable() { return false; }
        @Override public boolean isDirectory() { return data==null; }
        @Override public boolean isValid() { return true; }
        @Override public long getLength() { return data==null ? 0 : data.size; }
        @Override public long getTimeStamp() { return 0; }
        @Override public long getModificationStamp() { return 0; }
        @Override public void refresh(boolean a, boolean b, Runnable after) { if (after!=null) after.run(); }
        @Override public OutputStream getOutputStream(Object requestor, long stamp, long time) {
            throw new UnsupportedOperationException();
        }
        @Override public InputStream getInputStream() throws IOException {
            if (data==null) throw new IOException("Cannot read a directory");
            return data.open();
        }
        @Override public byte[] contentsToByteArray() throws IOException {
            if (data==null) return new byte[0];
            try (DataInputStream stream = new DataInputStream(getInputStream())) {
                byte[] result = new byte[data.size];
                stream.readFully(result);
                return result;
            }
        }
    }
}
