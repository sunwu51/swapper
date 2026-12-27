package w.core;

import w.web.message.LineWatchMessage;
import w.web.message.OuterWatchMessage;
import w.web.message.WatchMessage;
import w.web.message.WatchScriptMessage;

import java.util.Map;

public final class WatchScript {
    private static final Object SKIP = new Object();
    private final CompiledScript compiled;
    private final Engine language;
    private final boolean scriptOnly;

    private WatchScript(CompiledScript compiled, Engine language, boolean scriptOnly) {
        this.language = language;
        this.compiled = compiled;
        this.scriptOnly = scriptOnly;
    }

    public static WatchScript compile(String source, boolean scriptOnly, ClassLoader target) throws Exception {
        WatchMessage message = new WatchMessage();
        message.setGroovy(source);
        return fromRequest(message, scriptOnly, target);
    }

    public static WatchScript fromRequest(WatchScriptMessage message, boolean scriptOnly, ClassLoader target)
            throws Exception {
        Engine language = Engine.script(message.getEngine());
        String source = message.scriptSource();
        if (message.getLibraries() != null && !message.getLibraries().isEmpty()
                && (language != Engine.KOTLIN || source == null || source.trim().isEmpty())) {
            throw new IllegalArgumentException("libraries require a Kotlin script");
        }
        if (source == null || source.trim().isEmpty()) {
            if (scriptOnly) {
                throw new IllegalArgumentException("scriptOnly requires a script");
            }
            return null;
        }
        boolean locals = message instanceof OuterWatchMessage && ((OuterWatchMessage) message).isPrintLvt();
        CompiledScript compiled = language == Engine.KOTLIN
                ? KotlinScript.compile(source, target, message.getType(), locals, message.getLibraries())
                : GroovyScript.compile(source, target);
        return new WatchScript(compiled, language, scriptOnly || message instanceof LineWatchMessage);
    }

    private Object run(Map<String, Object> values) throws Throwable {
        values.put("skip", compiled.skipBinding());
        return compiled.execute(values, Object.class);
    }

    public String engine() {
        return language.label();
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
}
