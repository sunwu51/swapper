package w.core;

import lombok.Data;
import w.Global;
import w.core.asm.Tool;
import w.util.JarInJarClassLoader;
import w.util.SpringUtils;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.HashMap;
import javax.script.ScriptEngine;
import javax.script.ScriptContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static w.Attach.currentUrl;

/**
 * @author Frank
 * @date 2024/7/30 22:58
 */
@Data
public class GroovyBundle {
    private static final Map<ClassLoader, EngineContext> ENGINES = new IdentityHashMap<>();
    private static ClassLoader groovyLibraryClassLoader;

    public static Object eval(String script) throws Exception {
        return eval(script, Global.getClassLoader());
    }

    public static Object eval(String script, ClassLoader targetClassLoader) throws Exception {
        if (script.startsWith("!")) {
            return executeCmd(Arrays.asList(script.substring(1).split(" ")));
        }
        GroovyLibraries.prepare(targetClassLoader);
        EngineContext context = engineContext(targetClassLoader);
        synchronized (context) {
            Thread thread = Thread.currentThread();
            ClassLoader original = thread.getContextClassLoader();
            try {
                thread.setContextClassLoader(context.classLoader);
                Map<String, Object> engineBindings = ((ScriptEngine) context.engine).getBindings(ScriptContext.ENGINE_SCOPE);
                Map<String, Object> values = new HashMap<>(engineBindings);
                values.put("ctx", SpringUtils.getSpringBootApplicationContext());
                Map<String,String> mdc = Tool.getMdcContextMap(Tool.resolveMdcReader(targetClassLoader));
                values.put("mdc", mdc == null ? new HashMap<String,String>() : mdc);
                GroovyLibraries.Invocation libraries = GroovyLibraries.invocation(targetClassLoader, values);
                libraries.bindAll();
                Map<String, Object> saved = new HashMap<>();
                for (String namespace : libraries.instances.keySet()) {
                    if (engineBindings.containsKey(namespace)) saved.put(namespace, engineBindings.get(namespace));
                    engineBindings.put(namespace, values.get(namespace));
                }
                try {
                    return context.evalMethod.invoke(context.engine, script);
                } finally {
                    for (String namespace : libraries.instances.keySet()) {
                        if (saved.containsKey(namespace)) engineBindings.put(namespace, saved.get(namespace));
                        else engineBindings.remove(namespace);
                    }
                }
            } finally {
                thread.setContextClassLoader(original);
            }
        }
    }

    private static EngineContext engineContext(ClassLoader targetClassLoader) throws Exception {
        synchronized (ENGINES) {
            EngineContext existing = ENGINES.get(targetClassLoader);
            if (existing != null) {
                return existing;
            }
            EngineContext created = createEngineContext(targetClassLoader);
            ENGINES.put(targetClassLoader, created);
            return created;
        }
    }

    private static EngineContext createEngineContext(ClassLoader targetClassLoader) throws Exception {
        WGroovyClassLoader classLoader = new WGroovyClassLoader(
                groovyLibraryClassLoader(), targetClassLoader);
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(classLoader);
            Class<?> engineClass = classLoader.loadClass("org.codehaus.groovy.jsr223.GroovyScriptEngineImpl");
            Class<?> groovyClassLoaderClass = classLoader.loadClass("groovy.lang.GroovyClassLoader");
            Object engine = engineClass.getConstructor(groovyClassLoaderClass)
                    .newInstance(groovyClassLoaderClass.newInstance());
            engineClass.getMethod("put", String.class, Object.class)
                    .invoke(engine, "ctx", SpringUtils.getSpringBootApplicationContext());
            return new EngineContext(classLoader, engine,
                    engineClass.getMethod("eval", String.class));
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    static synchronized ClassLoader groovyLibraryClassLoader() throws Exception {
        // Exploded builds have Maven dependencies on the class path instead of W-INF/lib.
        if (groovyLibraryClassLoader == null && currentUrl().getPath().endsWith("/")) {
            groovyLibraryClassLoader = new URLClassLoader(new URL[]{
                    groovy.lang.Script.class.getProtectionDomain().getCodeSource().getLocation(),
                    groovy.json.JsonOutput.class.getProtectionDomain().getCodeSource().getLocation(),
                    org.codehaus.groovy.jsr223.GroovyScriptEngineImpl.class.getProtectionDomain().getCodeSource().getLocation()
            }, ClassLoader.getSystemClassLoader().getParent());
        }
        if (groovyLibraryClassLoader == null) {
            groovyLibraryClassLoader = new JarInJarClassLoader(
                    currentUrl(), "W-INF/lib", ClassLoader.getSystemClassLoader().getParent());
        }
        return groovyLibraryClassLoader;
    }

    static int engineCount() {
        synchronized (ENGINES) {
            return ENGINES.size();
        }
    }

    public static void clearEngines() {
        synchronized (ENGINES) {
            for (EngineContext context : ENGINES.values()) {
                synchronized (context) {
                    try {
                        context.classLoader.close();
                    } catch (IOException e) {
                        Global.error("close Groovy ClassLoader error", e);
                    }
                }
            }
            ENGINES.clear();
        }
    }

    private static String executeCmd(List<String> args) throws Exception {
        ProcessBuilder builder = new ProcessBuilder();
        List<String> command = new ArrayList<>();
        String os = System.getProperty("os.name").toLowerCase();

        if (os.contains("win")) {
            command.add("cmd.exe");
            command.add("/c");
        } else {
            command.add("sh");
            command.add("-c");
        }
        command.add(String.join(" ", args));
        builder.command(command);
        Process process = builder.start();

        StringBuilder output = new StringBuilder();
        new Thread(() -> {
            BufferedReader stdout = new BufferedReader(new InputStreamReader(process.getInputStream()));
            BufferedReader stderr = new BufferedReader(new InputStreamReader(process.getErrorStream()));
            String line;
            try {
                while ((line = stdout.readLine()) != null) {
                    output.append(line).append('\n');
                }
                while ((line = stderr.readLine()) != null) {
                    output.append(line).append('\n');
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }).start();
        return process.waitFor(10, TimeUnit.SECONDS) ? output.toString() : "timeout";
    }

    private static final class EngineContext {
        private final WGroovyClassLoader classLoader;
        private final Object engine;
        private final Method evalMethod;

        private EngineContext(WGroovyClassLoader classLoader, Object engine, Method evalMethod) {
            this.classLoader = classLoader;
            this.engine = engine;
            this.evalMethod = evalMethod;
        }
    }

    public static class WGroovyClassLoader extends URLClassLoader {
        private final ClassLoader delegate;
        private final ClassLoader agentClassLoader;
        private final boolean preferTarget;

        public WGroovyClassLoader(ClassLoader parent, ClassLoader delegate) throws Exception {
            this(parent, delegate, false);
        }

        WGroovyClassLoader(ClassLoader parent, ClassLoader delegate, boolean preferTarget) throws Exception {
            super(preferTarget ? new URL[0] : new URL[]{currentUrl()}, parent);
            this.preferTarget = preferTarget;
            this.delegate = delegate;
            this.agentClassLoader = GroovyBundle.class.getClassLoader();
        }

        @Override
        public Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (isAgentApiClass(name)) {
                if (preferTarget && delegate != null) {
                    try {
                        return delegate.loadClass(name);
                    } catch (ClassNotFoundException ignored) {
                        // An isolated application may not see agent APIs.
                    }
                }
                return agentClassLoader.loadClass(name);
            }
            try {
                return getParent().loadClass(name);
            } catch (ClassNotFoundException e) {
                if (delegate == null) {
                    return Class.forName(name, false, null);
                }
                return delegate.loadClass(name);
            }
        }

        private boolean isAgentApiClass(String name) {
            return name.equals("w.Global")
                    || name.startsWith("w.util.")
                    || name.startsWith("w.core.")
                    || name.startsWith("w.web.message.");
        }
    }
}
