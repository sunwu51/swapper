package w.core.diagnostic;

import w.core.WatchScript;

public final class WatchConfig {
    private final String id;
    private final String traceId;
    private final String methodSignature;
    private final int printFormat;
    private final int minCost;
    private final int depthForJson;
    private final WatchScript script;

    public WatchConfig(String id, String traceId, String methodSignature, int printFormat,
                       int minCost, int depthForJson, WatchScript script) {
        this.script = script;
        this.id = id;
        this.traceId = traceId;
        this.methodSignature = methodSignature;
        this.printFormat = printFormat;
        this.minCost = minCost;
        this.depthForJson = depthForJson;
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

    public int getMinCost() {
        return minCost;
    }

    public int getDepthForJson() {
        return depthForJson;
    }
}
