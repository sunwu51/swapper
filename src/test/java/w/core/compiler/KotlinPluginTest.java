package w.core.compiler;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class KotlinPluginTest {
    @TempDir Path dir;

    private byte[] bundle() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(bytes)) {
            for (String name : new String[]{"kotlin-stdlib-2.4.21.jar", "kotlin-compiler-embeddable-2.4.21.jar",
                    "plugins/swapper-classpath.jar"}) {
                jar.putNextEntry(new JarEntry(name));
                jar.write(1);
                jar.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private KotlinPlugin plugin(byte[] bytes, String url) throws Exception {
        StringBuilder hash = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) hash.append(String.format("%02x", b));
        return new KotlinPlugin(dir.resolve("user's home"), url, hash.toString(), bytes.length);
    }

    private void await(KotlinPlugin kit, String state) throws Exception {
        for (int i = 0; i < 500; i++) {
            if (state.equals(kit.status().get("state"))) return;
            Thread.sleep(10);
        }
        fail(kit.status().toString());
    }

    @Test void missingGivesManualCommandAndOfflineJarRequiresNoNetwork() throws Exception {
        byte[] bytes = bundle();
        String url = "https://example.invalid/v1/swapper-kotlin.jar";
        KotlinPlugin kit = plugin(bytes, url);
        assertEquals("missing", kit.status().get("state"));
        String message = assertThrows(IllegalStateException.class, kit::require).getMessage();
        assertTrue(message.contains("Download Kotlin support") && message.contains("wget") && message.contains(url));
        Path file = Paths.get((String) kit.status().get("archive"));
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        assertEquals("local", kit.status().get("state"));
        assertTrue(Files.isRegularFile(kit.require().resolve("plugins/swapper-classpath.jar")));
        assertEquals("ready", plugin(bytes, url).status().get("state"));
    }

    @Test void onlyExplicitInstallDownloadsAndConcurrentRequestsShareProgress() throws Exception {
        byte[] bytes = bundle();
        AtomicInteger requests = new AtomicInteger();
        CountDownLatch resume = new CountDownLatch(1);
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/support", exchange -> {
            try {
                int attempt = requests.incrementAndGet();
                byte[] data = bytes.clone();
                if (attempt == 1) data[0] ^= 1;
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data, 0, 50);
                exchange.getResponseBody().flush();
                try {
                    resume.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                exchange.getResponseBody().write(data, 50, data.length - 50);
            } finally {
                exchange.close();
            }
        });
        http.start();
        try {
            KotlinPlugin kit = plugin(bytes, "http://127.0.0.1:" + http.getAddress().getPort() + "/support");
            assertThrows(IllegalStateException.class, kit::require);
            assertEquals(0, requests.get());
            kit.install();
            for (int i = 0; i < 300 && (Long) kit.status().get("downloadedBytes") == 0; i++) Thread.sleep(10);
            Map<String, Object> progress = kit.install();
            assertEquals("downloading", progress.get("state"));
            assertEquals(50L, progress.get("downloadedBytes"));
            assertEquals((long) bytes.length, progress.get("totalBytes"));
            assertThrows(IllegalStateException.class, kit::require);
            resume.countDown();
            await(kit, "failed");
            assertTrue(kit.status().get("error").toString().contains("SHA-256"));
            assertEquals(1, requests.get());
            kit.install();
            await(kit, "ready");
            assertEquals("ready", kit.install().get("state"));
            assertEquals(2, requests.get());
        } finally {
            resume.countDown();
            http.stop(0);
        }
    }
}
