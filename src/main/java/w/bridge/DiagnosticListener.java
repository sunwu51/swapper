package w.bridge;

/**
 * Bootstrap-visible callback contract implemented by the agent runtime.
 */
public interface DiagnosticListener {
    void info(Object message);

    void error(Object message, Throwable throwable);

    Object watchEnter(String id, Object[] args);

    void watchExit(Object token, long start, Object target, Object[] args,
                   Object result, Throwable throwable);

    void outerEnter(String id);

    void outerExit(String id);

    boolean outerShouldRecord(String id);

    Object outerCallEnter(String id, Object[] args);

    Object outerCallEnter(String id, Object[] args, String[] localNames, Object[] localValues);

    void outerCallExit(Object token, int line, long start, Object target, Object[] args,
                       Object result, Throwable throwable);

    Object traceEnter(String id);

    void traceRecursive(String id);

    void traceSubCall(String id, String key, long duration);

    void traceSubCallFailed(String id, String key, long start);

    void traceExit(Object token, long start);

    Object reserveLine(String id);

    void lineHit(Object token, String[] names, Object[] values);

    long monitorEnter(String id);

    void monitorExit(String id, long start, boolean error);
}
