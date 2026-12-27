package w.core;

import w.core.compiler.KotlinCompiler;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

/** Run a complete Kotlin file once, without Watch bindings or a persistent engine. */
public final class KotlinExec {
    private KotlinExec() {}

    public static Object execute(String source, ClassLoader target) throws Exception {
        return execute(source, target, null);
    }

    public static Object execute(String source, ClassLoader target, Map<String, String> libraries) throws Exception {
        if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("Exec body is required");
        Class<?> facade = KotlinCompiler.compileExec(source, target, libraries);
        Method entry;
        try {
            entry = facade.getDeclaredMethod("exec");
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException("Kotlin Exec requires a public top-level fun exec()", e);
        }
        if (!Modifier.isPublic(entry.getModifiers()) || !Modifier.isStatic(entry.getModifiers())) {
            throw new IllegalArgumentException("Kotlin Exec requires a public top-level fun exec()");
        }
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(target);
            Object result = entry.invoke(null);
            return result != null && result.getClass().getName().equals("kotlin.Unit") ? null : result;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IllegalStateException("Kotlin execution failed: " + cause, cause);
        } finally {
            thread.setContextClassLoader(original);
        }
    }
}
