package w.bridge;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JDK-only bridge. Diagnostic callback failures never affect application control flow.
 */
public final class DiagnosticBridge {
    private static volatile DiagnosticListener listener;

    // Replacement callbacks intentionally propagate exceptions, unlike diagnostic callbacks.
    private static final ConcurrentHashMap<String, MethodHandle> REPLACEMENTS = new ConcurrentHashMap<>();

    public static void registerReplacement(String id, MethodHandle handle) {
        REPLACEMENTS.put(id, handle);
    }

    public static MethodHandle replacement(String id) {
        return REPLACEMENTS.get(id);
    }

    public static void removeReplacement(String id) {
        REPLACEMENTS.remove(id);
    }

    private DiagnosticBridge() {
    }

    public static void setListener(DiagnosticListener value) {
        listener = value;
    }

    public static void info(Object message) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.info(message);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static void error(Object message) {
        error(message, null);
    }

    public static void error(Object message, Throwable throwable) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.error(message, throwable);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static Object reserveLine(String id) {
        try {
            DiagnosticListener current = listener;
            return current == null ? null : current.reserveLine(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void lineHit(Object token, String[] names, Object[] values) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.lineHit(token, names, values);
            }
        } catch (Throwable ignored) {
            // Preserve the original operand stack and control flow even if formatting fails.
        }
    }

    public static Object watchEnter(String id, Object[] args) {
        try {
            DiagnosticListener current = listener;
            return current == null ? null : current.watchEnter(id, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void watchExit(Object token, long start, Object target, Object[] args,
                                 Object result, Throwable throwable) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.watchExit(token, start, target, args, result, throwable);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static void outerEnter(String id) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.outerEnter(id);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static void outerExit(String id) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.outerExit(id);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static boolean outerShouldRecord(String id) {
        try {
            DiagnosticListener current = listener;
            return current != null && current.outerShouldRecord(id);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Object outerCallEnter(String id, Object[] args) {
        try {
            DiagnosticListener current = listener;
            return current == null ? null : current.outerCallEnter(id, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Object outerCallEnter(String id, Object[] args, String[] localNames, Object[] localValues) {
        try {
            DiagnosticListener current = listener;
            return current == null ? null : current.outerCallEnter(id, args, localNames, localValues);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void outerCallExit(Object token, int line, long start, Object target,
                                     Object[] args, Object result, Throwable throwable) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.outerCallExit(token, line, start, target, args, result, throwable);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static Object traceEnter(String id) {
        try {
            DiagnosticListener current = listener;
            return current == null ? null : current.traceEnter(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void traceRecursive(String id) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.traceRecursive(id);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static void traceSubCall(String id, String key, long duration) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.traceSubCall(id, key, duration);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    /**
     * @param key the call that was running when an exception was caught, null when there was none
     */
    public static void traceSubCallFailed(String id, String key, long start) {
        if (key == null) {
            return;
        }
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.traceSubCallFailed(id, key, start);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    public static void traceExit(Object token, long start) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.traceExit(token, start);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }

    /**
     * @return the call start in nanoseconds, or Long.MIN_VALUE when the call is not measured
     */
    public static long monitorEnter(String id) {
        try {
            DiagnosticListener current = listener;
            return current == null ? Long.MIN_VALUE : current.monitorEnter(id);
        } catch (Throwable ignored) {
            return Long.MIN_VALUE;
        }
    }

    public static void monitorExit(String id, long start, boolean error) {
        try {
            DiagnosticListener current = listener;
            if (current != null) {
                current.monitorExit(id, start, error);
            }
        } catch (Throwable ignored) {
            // Diagnostics must never change application control flow.
        }
    }
}
