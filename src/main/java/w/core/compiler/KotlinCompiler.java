package w.core.compiler;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import w.util.IOUtils;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only the standard library and the generated classes enter the application JVM. */
public final class KotlinCompiler {
    private static URLClassLoader runtime;

    private KotlinCompiler() {}

    public static Class<?> compile(String code, ClassLoader target, int generatedLines) throws Exception {
        return compile(code, target, generatedLines, null);
    }

    public static Class<?> compile(String code, ClassLoader target, int generatedLines,
                                   Map<String, String> libraries) throws Exception {
        return compileFile(code, target, generatedLines, libraries).loadClass("SwapperScriptKt");
    }

    public static Class<?> compileExec(String code, ClassLoader target, Map<String, String> libraries) throws Exception {
        ScriptLoader loader = compileFile(code, target, 0, libraries);
        return loader.loadClass(loader.fileFacade());
    }

    // Only run one compiler process at a time, even with concurrent client requests.
    private static synchronized ScriptLoader compileFile(String code, ClassLoader target, int generatedLines,
                                                         Map<String, String> libraries) throws Exception {
        Path plugin = KotlinPlugin.current().require();
        Path stdlib = plugin.resolve("kotlin-stdlib-" + KotlinPlugin.VERSION + ".jar");
        Path dir = Files.createTempDirectory("swapper-kotlin-");
        List<Path> sources = new ArrayList<>();
        Path jar = dir.resolve("script.jar");
        Path roots = dir.resolve("classpath.bin");
        Path output = dir.resolve("compiler.log");
        try {
            sources.add(dir.resolve("SwapperScript.kt"));
            Files.write(sources.get(0), code.getBytes(StandardCharsets.UTF_8));
            if (libraries != null) {
                for (Map.Entry<String, String> library : libraries.entrySet()) {
                    String name = library.getKey();
                    String text = library.getValue();
                    if (name == null || !name.matches("[A-Za-z_][A-Za-z0-9_]{0,99}")) {
                        throw new IllegalArgumentException("Invalid Kotlin library name: " + name);
                    }
                    if (text == null || text.trim().isEmpty()) {
                        throw new IllegalArgumentException("Empty Kotlin library: " + name);
                    }
                    Path file = dir.resolve("Library_" + name + ".kt");
                    if (Files.exists(file)) throw new IllegalArgumentException("Duplicate Kotlin library: " + name);
                    sources.add(file);
                    Files.write(file, text.getBytes(StandardCharsets.UTF_8));
                }
            }
            boolean hostKotlin = ClasspathResolver.write(roots, stdlib, target);
            if (runCompiler(plugin, roots, sources, jar, output) != 0) {
                String diagnostic = new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
                throw new IllegalArgumentException("Kotlin compilation failed: " + scriptLocations(diagnostic.replace(dir.toString() + java.io.File.separator, ""), generatedLines));
            }
            return new ScriptLoader(hostKotlin ? target : runtime(stdlib), target, jar);
        } finally {
            Files.deleteIfExists(roots);
            Files.deleteIfExists(output);
            Files.deleteIfExists(jar);
            for (Path source : sources) Files.deleteIfExists(source);
            Files.deleteIfExists(dir);
        }
    }

    private static ClassLoader runtime(Path stdlib) throws IOException {
        URL url = stdlib.toUri().toURL();
        if (runtime == null || !url.equals(runtime.getURLs()[0])) {
            runtime = new URLClassLoader(new URL[]{url}, ClassLoader.getSystemClassLoader().getParent());
        }
        return runtime;
    }

    private static String scriptLocations(String diagnostic, int generatedLines) {
        Matcher location = Pattern.compile("(?m)^.*?SwapperScript\\.kt:(\\d+):").matcher(diagnostic);
        StringBuffer message = new StringBuffer();
        while (location.find()) {
            int line = Integer.parseInt(location.group(1));
            location.appendReplacement(message, "script:" + (line > generatedLines ? line - generatedLines : line) + ":");
        }
        return location.appendTail(message).toString().trim();
    }

    private static int runCompiler(Path plugin, Path roots, List<Path> sources, Path jar, Path output)
            throws IOException, InterruptedException {
        String java = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder builder = new ProcessBuilder(System.getProperty("swapper.kotlin.java", java),
                "-Dswapper.compiler.roots=" + roots, "-Dfile.encoding=UTF-8", "-Xmx512m", "-cp", plugin.resolve("*").toString(),
                "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect",
                "-jvm-target", "1.8", "-Xplugin=" + plugin.resolve("plugins/swapper-classpath.jar"), "-d", jar.toString());
        for (Path source : sources) builder.command().add(source.toString());
        // Do not inherit application agents or debugger flags in the compiler process.
        for (String key : Arrays.asList("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")) {
            builder.environment().remove(key);
        }
        Process process = builder.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
                throw new IOException("Kotlin compilation timed out after 45s");
            }
            return process.exitValue();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    /** Retain every generated class (including lambdas) without retaining the temporary JAR. */
    private static final class ScriptLoader extends ClassLoader implements w.util.ClassLoaderUtils.Temporary {
        private final ClassLoader target;
        private final Map<String, byte[]> classes = new HashMap<>();

        ScriptLoader(ClassLoader runtime, ClassLoader target, Path jar) throws IOException {
            super(runtime);
            this.target = target;
            try (JarInputStream input = new JarInputStream(Files.newInputStream(jar))) {
                JarEntry entry;
                while ((entry = input.getNextJarEntry()) != null) {
                    String name = entry.getName();
                    if (name.endsWith(".class")) {
                        classes.put(name.substring(0, name.length() - 6).replace('/', '.'), IOUtils.readAllBytes(input));
                    }
                }
            }
        }

        // Kotlin metadata identifies the file facade even with a package or @file:JvmName.
        String fileFacade() {
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                ClassNode node = new ClassNode();
                new ClassReader(entry.getValue()).accept(node,
                        ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
                // Libraries can also have top-level functions, including their own exec().
                if (!"SwapperScript.kt".equals(node.sourceFile)) continue;
                if (node.visibleAnnotations == null) continue;
                for (AnnotationNode annotation : node.visibleAnnotations) {
                    if (!"Lkotlin/Metadata;".equals(annotation.desc) || annotation.values == null) continue;
                    for (int i = 0; i < annotation.values.size(); i += 2) {
                        if ("k".equals(annotation.values.get(i))) {
                            int kind = (Integer) annotation.values.get(i + 1);
                            if (kind == 2 || kind == 4) return entry.getKey();
                        }
                    }
                }
            }
            throw new IllegalArgumentException("Kotlin Exec requires a public top-level fun exec()");
        }

        // Only classes emitted by this compilation take precedence over the host.
        @Override
        protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!classes.containsKey(name)) return super.loadClass(name, resolve);
            Class<?> type = findClass(name);
            if (resolve) resolveClass(type);
            return type;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.remove(name);
            if (bytes != null) return defineClass(name, bytes, 0, bytes.length);
            try {
                return Class.forName(name, false, target);
            } catch (ClassNotFoundException e) {
                if (name.startsWith("w.")) return KotlinCompiler.class.getClassLoader().loadClass(name);
                throw e;
            }
        }
    }
}
