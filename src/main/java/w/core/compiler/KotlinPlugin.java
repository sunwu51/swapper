package w.core.compiler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.stream.Stream;

/** A release pins its companion jar. Only an explicit install request may start network I/O. */
public final class KotlinPlugin {
    static final String VERSION = "2.4.21";
    private static final String FILE = "swapper-kotlin.jar";
    private static final Properties RELEASE = release();
    private static KotlinPlugin instance;

    private final Path directory;
    private final Path archive;
    private final Path runtime;
    private final String url;
    private final String sha256;
    private final long size;
    private volatile long received;
    private volatile String phase;
    private String failure;

    private static Properties release() {
        Properties properties = new Properties();
        try (InputStream in = KotlinPlugin.class.getResourceAsStream("kotlin-release.properties")) {
            if (in != null) properties.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read Kotlin release metadata", e);
        }
        return properties;
    }

    public static synchronized KotlinPlugin current() {
        String version = RELEASE.getProperty("version", "dev");
        String hash = RELEASE.getProperty("sha256", "");
        Path base = Paths.get(System.getProperty("user.home"), ".swapper", "plugins", "kotlin", VERSION);
        Path directory = Paths.get(System.getProperty("swapper.kotlin.dir", base.toString())).toAbsolutePath();
        if (instance == null || !instance.directory.equals(directory)) {
            instance = new KotlinPlugin(directory, "https://github.com/sunwu51/swapper/releases/download/v"
                    + version + "/" + FILE, hash, Long.parseLong(RELEASE.getProperty("bytes", "0")));
        }
        return instance;
    }

    KotlinPlugin(Path directory, String url, String sha256, long size) {
        this.directory = directory;
        this.url = url;
        this.sha256 = sha256;
        this.size = size;
        Path pair = directory.resolve("v" + RELEASE.getProperty("version", "dev"));
        archive = pair.resolve(FILE);
        runtime = pair.resolve("runtime-" + sha256);
    }

    private boolean paired() {
        return size > 0 && sha256.matches("[a-f0-9]{64}");
    }

    private static boolean complete(Path path) {
        return Files.isRegularFile(path.resolve("plugins/swapper-classpath.jar"))
                && Files.isRegularFile(path.resolve("kotlin-stdlib-" + VERSION + ".jar"))
                && Files.isRegularFile(path.resolve("kotlin-compiler-embeddable-" + VERSION + ".jar"));
    }

    private Path installed() {
        if (paired() && complete(runtime)) return runtime;
        // Preserve manually installed compiler directories and source builds.
        return complete(directory) ? directory : null;
    }

    private String command() {
        String path = "'" + archive.getParent().toString().replace("'", "'\\''") + "'";
        return "mkdir -p " + path + " && cd " + path + " && wget -O " + FILE + ".part '" + url
                + "' && mv " + FILE + ".part " + FILE;
    }

    private String instructions() {
        if (!paired()) return "This source build has no paired release. Run ./mvnw -f plugins/kotlin/pom.xml package"
                + " as the target JVM user or set -Dswapper.kotlin.dir to the unpacked plugin directory.";
        return "Click Download Kotlin support in the Swapper Web UI, or run on the target host as the JVM user:\n"
                + command() + "\nFor offline use, copy the matching release jar to " + archive + " and retry.";
    }

    public synchronized Map<String, Object> status() {
        Map<String, Object> info = new LinkedHashMap<>();
        boolean ready = installed() != null;
        boolean local = Files.isRegularFile(archive);
        String state = phase != null ? phase : ready ? "ready" : failure != null ? "failed" : local ? "local" : "missing";
        info.put("state", state);
        info.put("version", VERSION);
        info.put("downloadedBytes", received);
        info.put("totalBytes", size);
        info.put("canDownload", paired());
        info.put("instructions", instructions());
        if (paired()) {
            info.put("url", url);
            info.put("archive", archive.toString());
            info.put("command", command());
            info.put("sha256", sha256);
        }
        if (!ready && failure != null) info.put("error", failure);
        return info;
    }

    public synchronized Map<String, Object> install() {
        if (phase != null || installed() != null || !paired()) return status();
        boolean local = Files.isRegularFile(archive) && failure == null;
        begin(local);
        Thread worker = new Thread(() -> prepare(local), "swapper-kotlin-install");
        worker.setDaemon(true);
        worker.setContextClassLoader(KotlinPlugin.class.getClassLoader());
        worker.start();
        return status();
    }

    Path require() {
        synchronized (this) {
            Path path = installed();
            if (path != null) return path;
            if (phase != null) throw new IllegalStateException("Kotlin support is " + phase + ". Retry when ready.");
            if (!paired() || !Files.isRegularFile(archive)) {
                throw new IllegalStateException("Kotlin support missing. " + instructions());
            }
            begin(true);
        }
        // wget/offline installation is completed locally, without contacting GitHub.
        prepare(true);
        synchronized (this) {
            Path path = installed();
            if (path != null) return path;
            throw new IllegalStateException("Kotlin support installation failed: " + failure + ". " + instructions());
        }
    }

    private void begin(boolean local) {
        failure = null;
        received = 0;
        phase = local ? "verifying" : "downloading";
    }

    private void prepare(boolean local) {
        Path staging = null;
        String error = null;
        try {
            Files.createDirectories(archive.getParent());
            staging = Files.createTempDirectory(archive.getParent(), ".install-");
            Path bundle = staging.resolve(FILE);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = local ? Files.newInputStream(archive) : download();
                 OutputStream out = Files.newOutputStream(bundle)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (received + count > size) throw new IOException("Kotlin jar exceeds expected size");
                    out.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    received += count;
                }
            }
            phase = "verifying";
            StringBuilder hash = new StringBuilder();
            for (byte b : digest.digest()) hash.append(String.format("%02x", b));
            if (received != size || !sha256.equals(hash.toString())) {
                throw new IOException("Kotlin jar size or SHA-256 mismatch. Use the same release as swapper.jar");
            }
            phase = "installing";
            Path extracted = Files.createDirectory(staging.resolve("runtime"));
            Files.createDirectory(extracted.resolve("plugins"));
            try (JarInputStream jar = new JarInputStream(Files.newInputStream(bundle))) {
                JarEntry entry;
                while ((entry = jar.getNextJarEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String name = entry.getName();
                    if (!name.matches("[a-zA-Z0-9_.-]+\\.jar") && !"plugins/swapper-classpath.jar".equals(name)) {
                        throw new IOException("Unexpected Kotlin bundle entry: " + name);
                    }
                    Files.copy(jar, extracted.resolve(name));
                }
            }
            if (!complete(extracted)) throw new IOException("Incomplete Kotlin support jar");
            if (!complete(runtime)) Files.move(extracted, runtime, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            if (!complete(runtime)) error = e.toString();
        } finally {
            if (staging != null) {
                try (Stream<Path> paths = Files.walk(staging)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // The private staging directory is never on the compiler classpath.
                }
            }
            synchronized (this) {
                failure = error;
                phase = null;
            }
        }
    }

    private InputStream download() throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "Swapper-Kotlin-Installer");
        int code = connection.getResponseCode();
        if (code != 200) {
            connection.disconnect();
            throw new IOException("Kotlin download failed (HTTP " + code + ") from " + url);
        }
        return connection.getInputStream();
    }
}
