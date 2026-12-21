package w.core;

import w.core.asm.Tool;
import w.util.SpringUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Owned by one diagnostic config. In-flight tokens keep their compiled version alive. */
public final class WatchScript {
    private static final Object SKIP = new Object();
    private final Constructor<?> binding;
    private final Constructor<?> script;
    private final Constructor<?> closure;
    private final Method run;
    private final Class<?> gStringClass;
    private final boolean scriptOnly;
    private final Method mdcReader;

    public static WatchScript compile(String source, boolean scriptOnly, String ognl, ClassLoader target) throws Exception {
        if (source == null || source.trim().isEmpty()) {
            if (scriptOnly) {
                throw new IllegalArgumentException("scriptOnly requires groovy");
            }
            return null;
        }
        if (ognl != null && !ognl.trim().isEmpty()) {
            throw new IllegalArgumentException("Choose either groovy or ognl");
        }
        ClassLoader loader = new GroovyBundle.WGroovyClassLoader(GroovyBundle.groovyLibraryClassLoader(), target, true);
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            return new WatchScript(source, scriptOnly, loader, target);
        } catch (InvocationTargetException e) {
            throw new IllegalArgumentException("Groovy compilation failed: " + e.getCause(), e.getCause());
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    // The packaged agent keeps Groovy inside W-INF/lib, invisible to the agent loader.
    private WatchScript(String source, boolean scriptOnly, ClassLoader loader, ClassLoader targetLoader) throws Exception {
        this.mdcReader = Tool.resolveMdcReader(targetLoader);
        this.scriptOnly = scriptOnly;
        Class<?> compiler = loader.loadClass("groovy.lang.GroovyClassLoader");
        Object instance = compiler.getConstructor(ClassLoader.class).newInstance(loader);
        Class<?> compiled = (Class<?>) compiler.getMethod("parseClass", String.class).invoke(instance, source);
        gStringClass = loader.loadClass("groovy.lang.GString");
        Class<?> base = loader.loadClass("groovy.lang.Script");
        if (!base.isAssignableFrom(compiled)) {
            throw new IllegalArgumentException("Expected an executable Groovy script");
        }
        Class<?> bindingClass = loader.loadClass("groovy.lang.Binding");
        binding = bindingClass.getConstructor(Map.class);
        script = compiled.getConstructor(bindingClass);
        closure = loader.loadClass("org.codehaus.groovy.runtime.MethodClosure")
                .getConstructor(Object.class, String.class);
        run = base.getMethod("run");
    }

    public static Object skip() {
        return SKIP;
    }

    public boolean isTextResult(Object value) {
        return value instanceof String || gStringClass.isInstance(value);
    }

    public boolean isScriptOnly() {
        return scriptOnly;
    }

    public Object execute(Object target, Object[] args, Object result, Throwable error, long cost, Integer line)
            throws Throwable {
        return execute(target, args, result, error, cost, line, null);
    }

    public Object execute(Object target, Object[] args, Object result, Throwable error, long cost, Integer line,
                          Map<String, Object> locals) throws Throwable {
        Map<String, Object> values = new HashMap<>();
        values.put("target", target);
        values.put("args", args);
        values.put("result", result);
        values.put("error", error);
        values.put("cost", cost);
        values.put("line", line);
        values.put("ctx", SpringUtils.getSpringBootApplicationContext());
        Map<String, String> mdc = Tool.getMdcContextMap(mdcReader);
        values.put("mdc", mdc == null ? new HashMap<String, String>() : mdc);
        if (locals != null) {
            values.put("locals", locals);
        }
        values.put("skip", closure.newInstance(WatchScript.class, "skip"));
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            return run.invoke(script.newInstance(binding.newInstance(values)));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            if (thread.getContextClassLoader() != original) {
                thread.setContextClassLoader(original);
            }
        }
    }
}
