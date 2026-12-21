package w.core.diagnostic;

import w.core.WatchScript;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class OuterWatchConfig {
    private final String id;
    private final String traceId;
    private final String methodSignature;
    private final int printFormat;
    private final String ognl;
    private final int depthForJson;
    private final boolean printLvt;
    private final Map<String, String> variables;
    private final WatchScript script;

    public OuterWatchConfig(String id, String traceId, String methodSignature, int printFormat,
                            String ognl, int depthForJson, boolean printLvt, Map<String, String> variables, WatchScript script) {
        this.script = script;
        this.id = id;
        this.traceId = traceId;
        this.methodSignature = methodSignature;
        this.printFormat = printFormat;
        this.ognl = ognl;
        this.depthForJson = depthForJson;
        this.printLvt = printLvt;
        this.variables = variables == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    public WatchScript getScript() {
        return script;
    }

    public String getId() {
        return id;
    }

    public String getTraceId() {
        return traceId;
    }

    public String getMethodSignature() {
        return methodSignature;
    }

    public int getPrintFormat() {
        return printFormat;
    }

    public String getOgnl() {
        return ognl;
    }

    public int getDepthForJson() {
        return depthForJson;
    }

    public boolean isPrintLvt() {
        return printLvt;
    }

    public Map<String, String> getVariables() {
        return variables;
    }
}
