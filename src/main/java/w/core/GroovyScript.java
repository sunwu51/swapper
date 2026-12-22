package w.core;

import w.core.asm.Tool;
import w.util.SpringUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** One isolated compilation per transformer, one Script and Binding per invocation. */
final class GroovyScript {
    private final Constructor<?> binding;
    private final Constructor<?> script;
    private final Constructor<?> closure;
    private final Method run;
    private final ClassLoader targetLoader;
    private final Method invokeMethod;
    private final Class<?> gStringClass;
    private final Method cast;
    private final Method mdcReader;

    static GroovyScript compile(String source, ClassLoader target) throws Exception {
        return compile(source, target, null);
    }

    /** A null className keeps Groovy's generated script name. */
    static GroovyScript compile(String source, ClassLoader target, String className) throws Exception {
        GroovyLibraries.prepare(target);
        return compileInternal(source, target, className);
    }

    static GroovyScript compileModule(String source, ClassLoader target) throws Exception {
        return compileInternal(source, target, null);
    }

    private static GroovyScript compileInternal(String source, ClassLoader target, String className) throws Exception {
        if (source == null || source.trim().isEmpty()) {
            throw new IllegalArgumentException("Groovy body is required");
        }
        ClassLoader loader = new GroovyBundle.WGroovyClassLoader(GroovyBundle.groovyLibraryClassLoader(), target, true);
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            return new GroovyScript(source, loader, target, className);
        } catch (InvocationTargetException e) {
            throw new IllegalArgumentException("Groovy compilation failed: " + e.getCause(), e.getCause());
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    // The packaged agent keeps Groovy inside W-INF/lib, invisible to the agent loader.
    private GroovyScript(String source, ClassLoader loader, ClassLoader targetLoader, String className)
            throws Exception {
        this.targetLoader = targetLoader;
        this.mdcReader = Tool.resolveMdcReader(targetLoader);
        cast = loader.loadClass("org.codehaus.groovy.runtime.typehandling.DefaultTypeTransformation")
                .getMethod("castToType", Object.class, Class.class);
        Class<?> compiler = loader.loadClass("groovy.lang.GroovyClassLoader");
        Object instance = compiler.getConstructor(ClassLoader.class).newInstance(loader);
        Class<?> compiled = className == null
                ? (Class<?>) compiler.getMethod("parseClass", String.class).invoke(instance, source)
                // Groovy derives the script class name from the file name.
                : (Class<?>) compiler.getMethod("parseClass", String.class, String.class)
                        .invoke(instance, source, className + ".groovy");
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
        invokeMethod = base.getMethod("invokeMethod", String.class, Object.class);
    }

    boolean isTextResult(Object value) {
        return value instanceof String || gStringClass.isInstance(value);
    }

    Object methodClosure(Object owner, String method) throws ReflectiveOperationException {
        return closure.newInstance(owner, method);
    }

    Map<String, Object> bindings(Object target, Object[] args) {
        Map<String, Object> values = new HashMap<>();
        values.put("target", target);
        values.put("args", args);
        values.put("ctx", SpringUtils.getSpringBootApplicationContext());
        Map<String, String> mdc = Tool.getMdcContextMap(mdcReader);
        values.put("mdc", mdc == null ? new HashMap<String, String>() : mdc);
        return values;
    }

    Object newInstance(Map<String, Object> values) throws ReflectiveOperationException {
        return script.newInstance(binding.newInstance(values));
    }

    private boolean isFunction(Method method) {
        String name = method.getName();
        return Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
                && !method.isSynthetic() && !name.equals("run") && !name.equals("main")
                && !name.startsWith("$") && !name.equals("getMetaClass") && !name.equals("setMetaClass");
    }

    boolean hasFunction(String name, int argc) {
        for (Method method : script.getDeclaringClass().getDeclaredMethods()) {
            if (isFunction(method) && method.getName().equals(name)
                    && (argc < 0 || method.getParameterCount() == argc)) return true;
        }
        return false;
    }

    List<String> functions() {
        List<String> names = new ArrayList<>();
        for (Method method : script.getDeclaringClass().getDeclaredMethods()) {
            if (isFunction(method) && !names.contains(method.getName())) names.add(method.getName());
        }
        Collections.sort(names);
        return names;
    }

    Object invokeFunction(Object module, String method, Object[] args) throws Throwable {
        try {
            return invokeMethod.invoke(module, method, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    Object execute(Map<String, Object> values, Class<?> returnType) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            GroovyLibraries.invocation(targetLoader, values).bindAll();
            return executeRaw(values, returnType);
        } finally {
            if (thread.getContextClassLoader() != original) thread.setContextClassLoader(original);
        }
    }

    Object executeRaw(Map<String, Object> values, Class<?> returnType) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            Object value = run.invoke(newInstance(values));
            if (returnType == void.class) {
                return null;
            }
            if (value == null && returnType.isPrimitive()) {
                throw new IllegalArgumentException("Groovy returned null for " + returnType.getName());
            }
            if (value == null || returnType.isInstance(value)) {
                return value;
            }
            return cast.invoke(null, value, returnType);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            if (thread.getContextClassLoader() != original) {
                thread.setContextClassLoader(original);
            }
        }
    }
}
