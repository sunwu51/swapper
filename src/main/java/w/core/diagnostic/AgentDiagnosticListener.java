package w.core.diagnostic;

import w.Global;
import w.bridge.DiagnosticListener;
import w.core.WatchScript;
import w.core.asm.Tool;
import w.core.model.OuterWatchTransformer;
import w.core.model.TraceTransformer;
import w.util.RequestUtils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent-side diagnostic implementation. Tokens retain stable configs across reset/delete.
 */
public final class AgentDiagnosticListener implements DiagnosticListener {
    private final ThreadLocal<Boolean> runningScript = new ThreadLocal<>();
    private final Map<String, WatchConfig> watchConfigs = new ConcurrentHashMap<>();
    private final Map<String, OuterWatchConfig> outerConfigs = new ConcurrentHashMap<>();
    private final Map<String, TraceConfig> traceConfigs = new ConcurrentHashMap<>();
    private final Map<String, LineWatchConfig> lineConfigs = new ConcurrentHashMap<>();
    private final ThreadLocal<Boolean> capturingLine = new ThreadLocal<>();
    private final Map<String, MonitorStats> monitors = new ConcurrentHashMap<>();
    private final ThreadLocal<Map<String, TraceConfig>> activeTraceConfigs =
            ThreadLocal.withInitial(HashMap::new);

    @Override
    public void info(Object message) {
        Global.info(message);
    }

    @Override
    public void error(Object message, Throwable throwable) {
        if (throwable == null) {
            Global.error(message);
        } else {
            Global.error(message, throwable);
        }
    }

    public void register(WatchConfig config) {
        watchConfigs.put(config.getId(), config);
    }

    public void register(OuterWatchConfig config) {
        outerConfigs.put(config.getId(), config);
    }

    public void register(TraceConfig config) {
        traceConfigs.put(config.getId(), config);
    }

    public void register(LineWatchConfig config) {
        lineConfigs.put(config.getId(), config);
    }

    @Override
    public Object reserveLine(String id) {
        LineWatchConfig config = lineConfigs.get(id);
        return config != null && capturingLine.get() == null && !Boolean.TRUE.equals(runningScript.get())
                && config.tryEnter() ? config : null;
    }

    @Override
    public void lineHit(Object token, String[] names, Object[] values) {
        LineWatchConfig config = (LineWatchConfig) token;
        WatchScript script = config.getScript();
        capturingLine.set(true);
        RequestUtils.fillCurThread(config.getTraceId());
        try {
            if (script == null) {
                Global.info(config.describe(names, values));
                return;
            }
            Map<String, Object> locals = collectLocals(names, values);
            String output = renderScript(script, config.getFormat(), config.getDepth(),
                    () -> script.executeAtLine(locals.get("this"), config.getLine(), locals));
            if (output != null && config.reserve()) {
                Global.info(output);
            }
        } finally {
            RequestUtils.clearRequestCtx();
            capturingLine.remove();
        }
    }

    public void register(MonitorStats stats) {
        monitors.put(stats.getId(), stats);
    }

    public void unregister(String id) {
        watchConfigs.remove(id);
        outerConfigs.remove(id);
        traceConfigs.remove(id);
        monitors.remove(id);
        lineConfigs.remove(id);
    }

    public boolean contains(String id) {
        return watchConfigs.containsKey(id)
                || outerConfigs.containsKey(id)
                || traceConfigs.containsKey(id)
                || lineConfigs.containsKey(id)
                || monitors.containsKey(id);
    }

    @Override
    public Object watchEnter(String id, Object[] args) {
        WatchConfig config = watchConfigs.get(id);
        if (config == null || Boolean.TRUE.equals(runningScript.get())) {
            return null;
        }
        String argsSnapshot = config.getScript() != null && config.getScript().isScriptOnly()
                ? null : formatArgs(args, config.getPrintFormat(), config.getDepthForJson());
        RequestUtils.fillCurThread(config.getTraceId());
        return new Token(config, argsSnapshot);
    }

    @Override
    public void watchExit(Object opaqueToken, long start, Object target, Object[] args,
                          Object result, Throwable throwable) {
        if (!(opaqueToken instanceof Token) || !(((Token) opaqueToken).config instanceof WatchConfig)) {
            return;
        }
        Token token = (Token) opaqueToken;
        WatchConfig config = (WatchConfig) token.config;
        try {
            long cost = System.currentTimeMillis() - start;
            if (cost < config.getMinCost()) {
                return;
            }
            WatchScript script = config.getScript();
            String extra = renderScript(script, config.getPrintFormat(), config.getDepthForJson(),
                    () -> script.execute(target, args, result, throwable, cost, null, token.locals));
            if (extra == null) {
                return;
            }
            Global.checkCountAndUnload(config.getId());
            if (script != null && script.isScriptOnly()) {
                Global.info(extra);
                return;
            }
            StringBuilder message = new StringBuilder(config.getMethodSignature())
                    .append(", cost:").append(cost).append("ms, req:")
                    .append(token.argsSnapshot)
                    .append(", res:").append(format(result, config.getPrintFormat(), config.getDepthForJson()))
                    .append(", throw:").append(format(throwable, config.getPrintFormat(), config.getDepthForJson()))
                    .append(", mdc:")
                    .append(Tool.getMdcContextMapString(config.getPrintFormat(), config.getDepthForJson()));
            Global.info(message.append(extra));
        } finally {
            RequestUtils.clearRequestCtx();
        }
    }

    @Override
    public void outerEnter(String id) {
        OuterWatchTransformer.enterOuterWatch(id);
    }

    @Override
    public void outerExit(String id) {
        OuterWatchTransformer.exitOuterWatch(id);
    }

    @Override
    public boolean outerShouldRecord(String id) {
        return OuterWatchTransformer.shouldRecord(id);
    }

    @Override
    public Object outerCallEnter(String id, Object[] args) {
        return outerCallEnter(id, args, null, null);
    }

    @Override
    public Object outerCallEnter(String id, Object[] args, String[] localNames, Object[] localValues) {
        OuterWatchConfig config = outerConfigs.get(id);
        if (config == null || Boolean.TRUE.equals(runningScript.get())) {
            return null;
        }
        boolean scriptOnly = config.getScript() != null && config.getScript().isScriptOnly();
        String argsSnapshot = scriptOnly ? null : formatArgs(args, config.getPrintFormat(), config.getDepthForJson());
        Map<String, Object> locals = config.isPrintLvt() ? collectLocals(localNames, localValues) : null;
        String localsSnapshot = locals != null && !locals.isEmpty() && !scriptOnly
                ? format(locals, config.getPrintFormat(), config.getDepthForJson()) : null;
        RequestUtils.fillCurThread(config.getTraceId());
        return new Token(config, argsSnapshot, localsSnapshot, config.getScript() == null ? null : locals);
    }

    @Override
    public void outerCallExit(Object opaqueToken, int line, long start, Object target,
                              Object[] args, Object result, Throwable throwable) {
        if (!(opaqueToken instanceof Token) || !(((Token) opaqueToken).config instanceof OuterWatchConfig)) {
            return;
        }
        Token token = (Token) opaqueToken;
        OuterWatchConfig config = (OuterWatchConfig) token.config;
        try {
            long cost = System.currentTimeMillis() - start;
            WatchScript script = config.getScript();
            String extra = renderScript(script, config.getPrintFormat(), config.getDepthForJson(),
                    () -> script.execute(target, args, result, throwable, cost, line, token.locals));
            if (extra == null) {
                return;
            }
            Global.checkCountAndUnload(config.getId());
            if (script != null && script.isScriptOnly()) {
                Global.info(extra);
                return;
            }
            StringBuilder message = new StringBuilder("line: ").append(line)
                    .append(", ").append(config.getMethodSignature())
                    .append(", cost: ").append(cost).append("ms, req: ")
                    .append(token.argsSnapshot)
                    .append(token.localsSnapshot == null ? "" : ", lvt: " + token.localsSnapshot)
                    .append(", res: ")
                    .append(throwable == null
                            ? format(result, config.getPrintFormat(), config.getDepthForJson()) : null)
                    .append(", throw: ")
                    .append(throwable == null
                            ? null : format(throwable, config.getPrintFormat(), config.getDepthForJson()))
                    .append(", mdc: ")
                    .append(Tool.getMdcContextMapString(config.getPrintFormat(), config.getDepthForJson()));
            Global.info(message.append(extra));
        } finally {
            RequestUtils.clearRequestCtx();
        }
    }

    @Override
    public Object traceEnter(String id) {
        TraceConfig config = traceConfigs.get(id);
        if (config == null) {
            config = activeTraceConfigs.get().get(id);
            if (config == null) {
                return null;
            }
        }
        activeTraceConfigs.get().putIfAbsent(id, config);
        TraceTransformer.enterTrace(id);
        return new Token(config);
    }

    @Override
    public void traceRecursive(String id) {
        TraceTransformer.recursiveRecord(id);
    }

    @Override
    public void traceSubCall(String id, String key, long duration) {
        TraceTransformer.subTrace(id, key, duration, false);
    }

    @Override
    public void traceSubCallFailed(String id, String key, long start) {
        TraceTransformer.subTrace(id, key, System.currentTimeMillis() - start, true);
    }

    @Override
    public void traceExit(Object opaqueToken, long start) {
        if (!(opaqueToken instanceof Token) || !(((Token) opaqueToken).config instanceof TraceConfig)) {
            return;
        }
        TraceConfig config = (TraceConfig) ((Token) opaqueToken).config;
        boolean finished = false;
        try {
            finished = TraceTransformer.traceSummary(start, config.getMinCost(), config.getId(),
                    config.getTraceId(), config.getMethodSignature(), config.isIgnoreZero());
        } finally {
            if (finished || !TraceTransformer.hasTraceContext(config.getId())) {
                Map<String, TraceConfig> active = activeTraceConfigs.get();
                active.remove(config.getId());
                if (active.isEmpty()) {
                    activeTraceConfigs.remove();
                }
            }
        }
    }

    @Override
    public long monitorEnter(String id) {
        MonitorStats stats = monitors.get(id);
        return stats == null ? MonitorStats.NOT_RECORDED : stats.enter(System.nanoTime());
    }

    @Override
    public void monitorExit(String id, long start, boolean error) {
        if (start == MonitorStats.NOT_RECORDED) {
            return;
        }
        long now = System.nanoTime();
        MonitorStats stats = monitors.get(id);
        if (stats != null) {
            stats.exit(start, now, error);
        }
    }

    private String formatArgs(Object[] args, int printFormat, int depthForJson) {
        if (printFormat == 2) {
            return Global.toJson(args, depthForJson);
        }
        try {
            return Arrays.toString(args);
        } catch (Throwable e) {
            return formatError(e);
        }
    }

    // null suppresses the whole hit; a script null result is formatted as the text "null".
    private String renderScript(WatchScript script, int format, int depth, ScriptCall call) {
        if (script == null) {
            return "";
        }
        runningScript.set(true);
        try {
            Object value = call.run();
            if (value == WatchScript.skip()) {
                return null;
            }
            String output = script.isTextResult(value) ? value.toString() : format(value, format, depth);
            return script.isScriptOnly() ? output : ", " + script.engine() + ":" + output;
        } catch (Throwable failure) {
            return (script.isScriptOnly() ? "" : ", ") + script.engine() + " error: " + failure;
        } finally {
            runningScript.remove();
        }
    }

    private String format(Object value, int printFormat, int depthForJson) {
        if (value == null) {
            return "null";
        }
        if (printFormat == 2) {
            return Global.toJson(value, depthForJson);
        }
        try {
            return String.valueOf(value);
        } catch (Throwable e) {
            return formatError(e);
        }
    }

    private Map<String, Object> collectLocals(String[] names, Object[] values) {
        Map<String, Object> locals = new LinkedHashMap<>();
        if (names == null || values == null || names.length != values.length) {
            return locals;
        }
        for (int i = 0; i < names.length; i++) {
            locals.put(names[i], values[i]);
        }
        return locals;
    }

    private String formatError(Throwable e) {
        return "render error: " + e.getClass().getSimpleName() + ": " + e.getMessage();
    }

    private interface ScriptCall {
        Object run() throws Throwable;
    }

    private static final class Token {
        private final Object config;
        private final String argsSnapshot;
        private final String localsSnapshot;
        private final Map<String, Object> locals;

        private Token(Object config) {
            this(config, null);
        }

        private Token(Object config, String argsSnapshot) {
            this(config, argsSnapshot, null, null);
        }

        private Token(Object config, String argsSnapshot, String localsSnapshot, Map<String, Object> locals) {
            this.locals = locals;
            this.config = config;
            this.argsSnapshot = argsSnapshot;
            this.localsSnapshot = localsSnapshot;
        }
    }
}
