package w.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;

import static org.junit.jupiter.api.Assertions.*;

class JarInJarClassLoaderTest {
    private static final String SERVICE = "META-INF/services/example";
    private static final String CLASS = Fixture.class.getName().replace('.', '/') + ".class";

    @TempDir
    Path directory;

    public static class Fixture {
        public static String hello() {
            return "loaded";
        }
    }

    @Test
    void loadsClassesAndEnumeratesResourcesInClasspathOrder() throws Exception {
        byte[] first = library("first");
        URL root = agent(true, first, library("second"));
        try (JarInJarClassLoader loader = new JarInJarClassLoader(root, "W-INF/lib", null)) {
            Class<?> type = loader.loadClass(Fixture.class.getName());
            assertSame(loader, type.getClassLoader());
            assertEquals(root, type.getProtectionDomain().getCodeSource().getLocation());
            assertEquals("loaded", type.getMethod("hello").invoke(null));
            assertEquals(2, loader.getURLs().length);
            assertArrayEquals(first, bytes(loader.getURLs()[0]));
            assertArrayEquals(fixtureBytes(), bytes(loader.findResource(CLASS)));
            List<URL> services = Collections.list(loader.findResources(SERVICE));
            assertEquals(2, services.size());
            assertEquals(loader.findResource(SERVICE), services.get(0));
            assertEquals("first", text(services.get(0)));
            assertEquals("second", text(services.get(1)));
            assertEquals(6L, services.get(1).openConnection().getContentLengthLong());
            assertNull(loader.findResource("absent"));
            assertThrows(ClassNotFoundException.class, () -> loader.loadClass("missing.Class"));
        }
    }

    @Test
    void readsOnlyTheRequestedEntry() throws Exception {
        byte[] jar = library("lazy");
        // Damage only the first local header. The directory and the later class are intact.
        jar[0] = 0;
        try (JarInJarClassLoader loader = new JarInJarClassLoader(agent(true, jar), "W-INF/lib/", null)) {
            assertSame(loader, loader.loadClass(Fixture.class.getName()).getClassLoader());
            URL damaged = loader.findResource(SERVICE);
            assertNotNull(damaged);
            assertThrows(ZipException.class, damaged::openStream);
        }
    }

    @Test
    void independentStreamsCanReadConcurrently() throws Exception {
        URL root = agent(true, library("one"), library("two"));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try (JarInJarClassLoader loader = new JarInJarClassLoader(root, "W-INF/lib", null)) {
            List<URL> urls = Collections.list(loader.findResources(SERVICE));
            byte[] expected = fixtureBytes();
            Callable<Void> task = () -> {
                try (InputStream in = urls.get(0).openStream()) {
                    assertEquals('o', in.read());
                    assertArrayEquals(expected, bytes(loader.findResource(CLASS)));
                    assertEquals("two", text(urls.get(1)));
                    assertEquals('n', in.read());
                    assertEquals('e', in.read());
                    assertEquals(-1, in.read());
                }
                return null;
            };
            for (Future<Void> result : pool.invokeAll(Collections.nCopies(32, task))) {
                result.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void closeReleasesIndexAndInvalidatesPreviouslyFoundResources() throws Exception {
        URL root = agent(true, library("close"));
        JarInJarClassLoader loader = new JarInJarClassLoader(root, "W-INF/lib", null);
        URL resource = loader.findResource(SERVICE);
        loader.close();
        loader.close();
        assertNull(loader.findResource(SERVICE));
        assertFalse(loader.findResources(SERVICE).hasMoreElements());
        assertThrows(IOException.class, resource::openStream);
    }

    @Test
    void rejectsCompressedOrMalformedNestedJars() throws Exception {
        URL compressed = agent(false, library("compressed"));
        ZipException failure = assertThrows(ZipException.class,
                () -> new JarInJarClassLoader(compressed, "W-INF/lib", null));
        assertTrue(failure.getMessage().contains("STORED"));
        URL broken = agent(true, new byte[20]);
        assertThrows(ZipException.class, () -> new JarInJarClassLoader(broken, "W-INF/lib", null));
    }

    private URL agent(boolean stored, byte[]... libraries) throws IOException {
        Path path = directory.resolve("agent with spaces + 中文.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(path))) {
            out.setComment("outer comment");
            put(out, "W-INF/library/not-a-dependency.jar", new byte[1], false);
            for (int i = 0; i < libraries.length; i++) {
                put(out, "W-INF/lib/" + i + ".jar", libraries[i], stored);
            }
        }
        return path.toUri().toURL();
    }

    private static byte[] library(String provider) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream out = new JarOutputStream(bytes)) {
            out.setComment("inner comment");
            put(out, SERVICE, provider.getBytes(StandardCharsets.UTF_8), true);
            put(out, CLASS, fixtureBytes(), false);
        }
        return bytes.toByteArray();
    }

    private static void put(JarOutputStream out, String name, byte[] content, boolean stored) throws IOException {
        JarEntry entry = new JarEntry(name);
        if (stored) {
            CRC32 crc = new CRC32();
            crc.update(content);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(content.length);
            entry.setCrc(crc.getValue());
        }
        out.putNextEntry(entry);
        out.write(content);
        out.closeEntry();
    }

    private static byte[] fixtureBytes() throws IOException {
        return bytes(Fixture.class.getResource("/" + CLASS));
    }

    private static byte[] bytes(URL url) throws IOException {
        try (InputStream in = url.openStream()) {
            return IOUtils.readAllBytes(in);
        }
    }

    private static String text(URL url) throws IOException {
        return new String(bytes(url), StandardCharsets.UTF_8);
    }
}
