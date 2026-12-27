package w.core.compiler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import w.util.ClasspathEntry;
import w.util.ClasspathEntry.Kind;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class ClasspathResolverTest {
    @TempDir Path tmp;

    @Test void recognizesBothBootFormatsAndCustomDirectories() throws Exception {
        Path file = tmp.resolve("app + 中文.jar");
        String uri = file.toUri().toASCIIString();
        String classic = "jar:" + uri + "!/";
        String nested = "jar:nested:" + file.toUri().getRawPath() + "/!";
        for (String base : new String[]{classic, nested}) {
            assertEquals(new ClasspathEntry(file, Kind.DIRECTORY_IN_JAR, "APP/classes/"),
                    ClasspathResolver.parse(base + "APP/classes/!/"));
            assertEquals(new ClasspathEntry(file, Kind.NESTED_JAR, "lib/a b+c.jar"),
                    ClasspathResolver.parse(base + "lib/a%20b+c.jar!/"));
        }
    }

    @Test void preservesOrderDeduplicatesAndAddsFallbackAndAgent() throws Exception {
        Path jar = Files.createFile(tmp.resolve("host.jar"));
        URL first = tmp.toUri().toURL();
        URL library = new URL("jar:" + jar.toUri() + "!/lib/example.jar!/");
        Path descriptor = tmp.resolve("roots");
        Path fallback = tmp.resolve("stdlib.jar");
        try (URLClassLoader parent = new URLClassLoader(new URL[]{first}, null);
             URLClassLoader target = new URLClassLoader(new URL[]{library, first}, parent)) {
            assertFalse(ClasspathResolver.write(descriptor, fallback, target));
        }
        List<ClasspathEntry> roots = ClasspathEntry.read(descriptor);
        assertEquals(4, roots.size());
        assertEquals(tmp, roots.get(0).file);
        assertEquals(new ClasspathEntry(jar, Kind.NESTED_JAR, "lib/example.jar"), roots.get(1));
        assertEquals(fallback, roots.get(2).file);
        assertEquals(Paths.get(KotlinCompiler.class.getProtectionDomain().getCodeSource().getLocation().toURI()),
                roots.get(3).file);
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void compilesWithNestedStdlibAndSharesHostPair() throws Exception {
        Path dir = Paths.get(System.getProperty("swapper.kotlin.dir", System.getProperty("user.home")
                + "/.swapper/plugins/kotlin/2.4.21"));
        Path stdlib = dir.resolve("kotlin-stdlib-2.4.21.jar");
        byte[] bytes = Files.readAllBytes(stdlib);
        Path host = tmp.resolve("test app.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(host))) {
            ZipEntry entry = new ZipEntry("custom/lib/runtime.jar");
            CRC32 crc = new CRC32();
            crc.update(bytes);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(bytes.length);
            entry.setCrc(crc.getValue());
            out.putNextEntry(entry);
            out.write(bytes);
        }
        URL nested = new URL("jar:" + host.toUri() + "!/custom/lib/runtime.jar!/");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{stdlib.toUri().toURL()}, null) {
            @Override public URL[] getURLs() { return new URL[]{nested}; }
        }) {
            Class<?> script = KotlinCompiler.compile("fun run() = Pair(1, 2)", loader, 0);
            org.junit.jupiter.api.Assertions.assertTrue(w.util.ClassLoaderUtils.isTemporaryClassLoader(script.getClassLoader()));
            assertSame(loader.loadClass("kotlin.Pair"), script.getMethod("run").invoke(null).getClass());
        }
    }
}
