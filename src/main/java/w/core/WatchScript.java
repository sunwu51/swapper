package w.core;

import java.util.Map;

public final class WatchScript {
    private static final Object SKIP = new Object();
    private final GroovyScript compiled;
    private final boolean scriptOnly;

    private WatchScript(GroovyScript compiled, boolean scriptOnly) {
        this.compiled = compiled;
        this.scriptOnly = scriptOnly;
    }

    public static WatchScript compile(String source, boolean scriptOnly, ClassLoader target) throws Exception {
        if (source == null || source.trim().isEmpty()) {
            if (scriptOnly) {
                throw new IllegalArgumentException("scriptOnly requires groovy");
            }
            return null;
        }
        return new WatchScript(GroovyScript.compile(source, target), scriptOnly);
    }

    public static Object skip() {
        return SKIP;
    }

    public boolean isTextResult(Object value) {
        return compiled.isTextResult(value);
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
        Map<String, Object> values = compiled.bindings(target, args);
        values.put("result", result);
        values.put("error", error);
        values.put("cost", cost);
        values.put("line", line);
        if (locals != null) {
            values.put("locals", locals);
        }
        return run(values);
    }

    /** A line hit has no call outcome, so args, result, error and cost stay unbound instead of misleading nulls. */
    public Object executeAtLine(Object target, int line, Map<String, Object> locals) throws Throwable {
        Map<String, Object> values = compiled.bindings(target, null);
        values.remove("args");
        values.put("line", line);
        values.put("locals", locals);
        return run(values);
    }

    private Object run(Map<String, Object> values) throws Throwable {
        values.put("skip", compiled.methodClosure(WatchScript.class, "skip"));
        return compiled.execute(values, Object.class);
    }
}
