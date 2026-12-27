package w.util;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.security.CodeSource;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

/**
 * Loads classes and resources directly from STORED libraries in the agent JAR.
 * Only their ZIP indexes live as long as the loader.
 */
public class JarInJarClassLoader extends URLClassLoader {
    private final CodeSource codeSource;
    private final RandomAccessFile file;
    private volatile List<Library> libraries;

    public JarInJarClassLoader(URL jarUrl, String entryPrefix, ClassLoader parent) throws IOException {
        super(new URL[0], parent);
        codeSource = new CodeSource(jarUrl, (Certificate[]) null);
        try {
            file = new RandomAccessFile(new File(jarUrl.toURI()), "r");
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new IOException("Invalid agent JAR URL " + jarUrl, e);
        }
        try {
            String prefix = entryPrefix.endsWith("/") || entryPrefix.isEmpty() ? entryPrefix : entryPrefix + "/";
            Map<String, ZipIndex.Entry> jars = new ZipIndex(file).entries(
                    name -> name.startsWith(prefix) && name.endsWith(".jar"));
            List<Library> indexed = new ArrayList<>();
            for (Map.Entry<String, ZipIndex.Entry> jar : jars.entrySet()) {
                String path = jarUrl + "!/" + jar.getKey();
                addURL(urlFor(path, jar.getValue()));
                indexed.add(new Library(path, jar.getValue().nestedJar(jar.getKey())));
            }
            libraries = indexed;
        } catch (IOException | RuntimeException e) {
            file.close();
            throw e;
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String path = name.replace('.', '/') + ".class";
        for (Library library : libraries) {
            ZipIndex.Entry entry = library.entries.get(path);
            if (entry != null) {
                try {
                    byte[] data = entry.readClass();
                    return defineClass(name, data, 0, data.length, codeSource);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name + " in " + library.path, e);
                }
            }
        }
        throw new ClassNotFoundException(name);
    }

    @Override
    public URL findResource(String name) {
        for (Library library : libraries) {
            URL url = library.resource(name);
            if (url != null) {
                return url;
            }
        }
        return null;
    }

    @Override
    public Enumeration<URL> findResources(String name) throws IOException {
        List<URL> urls = new ArrayList<>();
        for (Library library : libraries) {
            URL url = library.resource(name);
            if (url != null) {
                urls.add(url);
            }
        }
        return Collections.enumeration(urls);
    }

    @Override
    public void close() throws IOException {
        libraries = Collections.emptyList();
        try {
            super.close();
        } finally {
            file.close();
        }
    }

    private static final class Library {
        private final String path;
        private final Map<String, ZipIndex.Entry> entries;

        Library(String path, ZipIndex index) throws IOException {
            this.path = path;
            this.entries = index.entries(name -> true);
        }

        URL resource(String name) {
            ZipIndex.Entry entry = entries.get(name);
            return entry == null ? null : urlFor(path + "!/" + name, entry);
        }
    }

    private static URL urlFor(String path, ZipIndex.Entry entry) {
        try {
            return new URL("nestedjar", "", -1, path, new URLStreamHandler() {
                @Override
                protected URLConnection openConnection(URL url) {
                    return new URLConnection(url) {
                        @Override
                        public void connect() {
                            connected = true;
                        }

                        @Override
                        public InputStream getInputStream() throws IOException {
                            connect();
                            return entry.open();
                        }

                        @Override
                        public int getContentLength() {
                            return entry.size;
                        }

                        @Override
                        public long getContentLengthLong() {
                            return entry.size;
                        }
                    };
                }
            });
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException("Invalid nested JAR URL " + path, e);
        }
    }
}
