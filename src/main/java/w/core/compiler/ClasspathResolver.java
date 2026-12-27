package w.core.compiler;

import w.util.ClasspathEntry;
import w.util.ClasspathEntry.Kind;

import java.io.File;
import java.io.IOException;
import java.net.*;
import java.nio.file.*;
import java.security.CodeSource;
import java.util.*;

/** Collect the selected loader's roots in standard parent-first delegation order. */
final class ClasspathResolver {
    private ClasspathResolver() {}

    static boolean write(Path descriptor, Path stdlib, ClassLoader target) throws Exception {
        Set<ClasspathEntry> roots = new LinkedHashSet<>();
        Deque<ClassLoader> chain = new ArrayDeque<>();
        for (ClassLoader cl = target; cl != null; cl = cl.getParent()) chain.push(cl);
        for (ClassLoader cl : chain) {
            if (cl == ClassLoader.getSystemClassLoader()) addPaths(roots, System.getProperty("java.class.path"));
            if (cl instanceof URLClassLoader) {
                for (URL url : ((URLClassLoader) cl).getURLs()) add(roots, url);
            }
        }
        String extra = System.getProperty("swapper.kotlin.classpath", "");
        addPaths(roots, extra);
        boolean hostKotlin;
        try {
            Class<?> unit = Class.forName("kotlin.Unit", false, target);
            CodeSource source = unit.getProtectionDomain().getCodeSource();
            if ((source == null || !add(roots, source.getLocation())) && extra.isEmpty()) {
                throw new IOException("Cannot locate host Kotlin stdlib. Set -Dswapper.kotlin.classpath");
            }
            hostKotlin = true;
        } catch (ClassNotFoundException missing) {
            roots.add(new ClasspathEntry(stdlib, Kind.FILE, ""));
            hostKotlin = false;
        }
        add(roots, KotlinCompiler.class.getProtectionDomain().getCodeSource().getLocation());
        ClasspathEntry.write(descriptor, roots);
        return hostKotlin;
    }

    private static void addPaths(Set<ClasspathEntry> roots, String paths) {
        if (paths == null) return;
        for (String path : paths.split(File.pathSeparator)) {
            if (!path.isEmpty() && Files.exists(Paths.get(path))) {
                roots.add(new ClasspathEntry(Paths.get(path), Kind.FILE, ""));
            }
        }
    }

    static boolean add(Set<ClasspathEntry> roots, URL url) throws Exception {
        if (url == null) return false;
        ClasspathEntry root = parse(url.toExternalForm());
        if (root == null || !Files.exists(root.file)) return false;
        roots.add(root);
        return true;
    }

    static ClasspathEntry parse(String url) throws URISyntaxException {
        if (url.startsWith("file:")) return new ClasspathEntry(Paths.get(new URI(url)), Kind.FILE, "");
        boolean nested = url.startsWith("jar:nested:");
        if (!nested && !url.startsWith("jar:file:")) return null;
        String path = nested ? "file:" + url.substring("jar:nested:".length()) : url.substring(4);
        int separator = path.indexOf(nested ? "/!" : "!/");
        if (separator < 0) return null;
        Path file = Paths.get(new URI(path.substring(0, separator)));
        String relative = path.substring(separator + 2);
        if (relative.endsWith("!/")) relative = relative.substring(0, relative.length()-2);
        if (relative.isEmpty()) return new ClasspathEntry(file, Kind.FILE, "");
        relative = new URI("file:/" + relative).getPath().substring(1);
        if (relative.endsWith(".jar")) return new ClasspathEntry(file, Kind.NESTED_JAR, relative);
        return new ClasspathEntry(file, Kind.DIRECTORY_IN_JAR, relative.endsWith("/") ? relative : relative + "/");
    }
}
