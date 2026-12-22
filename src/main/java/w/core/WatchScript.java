package w.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class WatchScript {
    private static final Object SKIP = new Object();
    private final GroovyScript compiled;
    private final boolean scriptOnly;
    private final boolean hasScript;
    private final ClassLoader loader;
    private final List<String> fields;

    private WatchScript(GroovyScript compiled, boolean scriptOnly, boolean hasScript,
                        ClassLoader loader, List<String> fields) {
        this.compiled = compiled;
        this.scriptOnly = scriptOnly;
        this.hasScript = hasScript;
        this.loader = loader;
        this.fields = fields == null ? Collections.emptyList() : new ArrayList<>(fields);
    }

    public static WatchScript compile(String source, boolean scriptOnly, ClassLoader target) throws Exception {
        return compile(source, scriptOnly, target, null);
    }

    public static WatchScript compile(String source, boolean scriptOnly, ClassLoader target,
                                      List<String> fields) throws Exception {
        boolean hasScript = source != null && !source.trim().isEmpty();
        if (!hasScript && scriptOnly) throw new IllegalArgumentException("scriptOnly requires groovy");
        if (!hasScript && (fields == null || fields.isEmpty())) return null;
        return new WatchScript(GroovyScript.compile(hasScript ? source : "return null", target),
                scriptOnly, hasScript, target, fields);
    }

    public static Object skip() { return SKIP; }

    public boolean isTextResult(Object value) { return compiled.isTextResult(value); }

    public boolean isScriptOnly() { return scriptOnly; }

    public Object execute(Object target, Object[] args, Object result, Throwable error, long cost, Integer line)
            throws Throwable {
        return execute(target, args, result, error, cost, line, null);
    }

    public Object execute(Object target, Object[] args, Object result, Throwable error, long cost, Integer line,
                          Map<String, Object> locals) throws Throwable {
        Output output = executeDetailed(target, args, result, error, cost, line, locals);
        if (output.failure != null) throw output.failure;
        return output.value;
    }

    public static final class Output {
        public Object value;
        public boolean hasScript;
        public Throwable failure;
        public Map<String, Object> fields = Collections.emptyMap();
    }

    public Output executeDetailed(Object target, Object[] args, Object result, Throwable error, long cost, Integer line,
                                  Map<String, Object> locals) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            Map<String, Object> values = compiled.bindings(target, args);
            values.put("result", result);
            values.put("error", error);
            values.put("cost", cost);
            values.put("line", line);
            if (locals != null) values.put("locals", locals);
            values.put("skip", compiled.methodClosure(WatchScript.class, "skip"));
            GroovyLibraries.Invocation invocation = GroovyLibraries.invocation(loader, values);
            Output output = new Output();
            output.hasScript = hasScript;
            invocation.bindAll();
            if (hasScript) {
                try {
                    output.value = compiled.executeRaw(values, Object.class);
                } catch (Throwable e) {
                    output.failure = e;
                }
            }
            if (output.value != SKIP) output.fields = invocation.fields(fields);
            return output;
        } finally {
            if (thread.getContextClassLoader() != original) thread.setContextClassLoader(original);
        }
    }
}
