package w.core;

import w.core.compiler.KotlinCompiler;
import w.web.message.MessageType;
import w.util.SpringUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;

/** A stateless Kotlin function, with a fresh set of arguments for each invocation. */
final class KotlinScript extends CompiledScript {
    private final Method entry;
    private final ClassLoader targetLoader;

    private KotlinScript(Method entry, ClassLoader targetLoader) {
        super(targetLoader);
        this.entry = entry;
        this.targetLoader = targetLoader;
    }

    private static String contextCast(ClassLoader loader) {
        try {
            Class.forName(SpringUtils.APP_CTX_CLASS_NAME, false, loader);
            // A context discovered in another application may use a different copy of Spring.
            return " as? " + SpringUtils.APP_CTX_CLASS_NAME;
        } catch (ClassNotFoundException | LinkageError | SecurityException unavailable) {
            return "";
        }
    }

    static KotlinScript compile(String source, ClassLoader loader, MessageType type, boolean printLvt)
            throws Exception {
        return compile(source, loader, type, printLvt, null);
    }

    static KotlinScript compile(String source, ClassLoader loader, MessageType type, boolean printLvt,
                                Map<String, String> libraries) throws Exception {
        // Keep leading imports at file scope. The inline block supports both a final expression and return.
        int body = 0;
        int end;
        while ((end = source.indexOf('\n', body)) >= 0) {
            String line = source.substring(body, end).trim();
            if (!line.isEmpty() && !line.startsWith("//") && !line.startsWith("import ") && !line.startsWith("import\t")) {
                break;
            }
            body = end + 1;
        }
        StringBuilder code = new StringBuilder(source.substring(0, body));
        code.append("@Suppress(\"UNCHECKED_CAST\", \"UNUSED_VARIABLE\")\n")
                .append("fun execute(bindings: Map<String, Any?>): Any? {\n")
                .append("val ctx = bindings[\"ctx\"]").append(contextCast(loader)).append("\n")
                .append("val mdc = bindings[\"mdc\"] as Map<String, String>\n")
                .append("val classLoader = bindings[\"classLoader\"] as ClassLoader?\n");
        code.append("val target = bindings[\"target\"]\n")
                .append("fun skip(): Any = bindings.getValue(\"skip\")!!\n");
        if (type != MessageType.LINE_WATCH) {
            code.append("val args = bindings[\"args\"] as Array<Any?>\n")
                    .append("val result = bindings[\"result\"]\n")
                    .append("val error = bindings[\"error\"] as Throwable?\n")
                    .append("val cost = bindings[\"cost\"] as Long\n");
        }
        if (type == MessageType.LINE_WATCH || type == MessageType.OUTER_WATCH) {
            code.append("val line = bindings[\"line\"] as Int\n");
        }
        if (type == MessageType.LINE_WATCH || printLvt) {
            code.append("val locals = bindings[\"locals\"] as Map<String, Any?>\n");
        }
        code.append("return kotlin.run<Any?> {\n");
        int generatedLines = (int) code.substring(body).chars().filter(c -> c == '\n').count();
        code.append(source.substring(body)).append("\n}\n}\n");
        Class<?> compiled = KotlinCompiler.compile(code.toString(), loader, generatedLines, libraries);
        return new KotlinScript(compiled.getMethod("execute", Map.class), loader);
    }

    @Override
    Object skipBinding() {
        return WatchScript.skip();
    }

    @Override
    Object execute(Map<String, Object> values, Class<?> returnType) throws Exception {
        if (returnType != Object.class) throw new IllegalArgumentException("Kotlin replacements are unsupported");

        values.put("classLoader", targetLoader);
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            Object result = entry.invoke(null, values);
            return result != null && result.getClass().getName().equals("kotlin.Unit") ? null : result;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IllegalStateException("Kotlin execution failed: " + cause, cause);
        } finally {
            if (thread.getContextClassLoader() != original) thread.setContextClassLoader(original);
        }
    }
}
