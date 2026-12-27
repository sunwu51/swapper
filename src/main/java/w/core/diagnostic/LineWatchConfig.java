package w.core.diagnostic;

import com.alibaba.fastjson2.JSON;
import w.Global;
import w.core.WatchScript;
import w.web.message.LineWatchMessage;

import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

public final class LineWatchConfig {
    private final UUID uuid;
    private final String traceId;
    private final String location;
    private final int format;
    private final int depth;
    private final int line;
    private final WatchScript script;
    private final AtomicInteger remaining;

    public LineWatchConfig(UUID uuid, LineWatchMessage request, WatchScript script) {
        this.uuid = uuid;
        this.script = script;
        line = request.getLine();
        traceId = request.getId();
        location = request.getSignature() + (request.getDescriptor() == null ? "" : request.getDescriptor())
                + ":" + request.getLine();
        format = request.getPrintFormat();
        depth = request.getDepthForJson();
        if ((format != 1 && format != 2) || depth < 1 || depth > 5) {
            throw new IllegalArgumentException("printFormat must be 1 or 2 and depthForJson must be 1..5");
        }
        remaining = new AtomicInteger(request.getMaxHit() > 0 ? request.getMaxHit() : Math.max(1, Global.getMaxHit()));
    }

    public String getId() {
        return uuid.toString();
    }

    String getTraceId() {
        return traceId;
    }

    int getFormat() {
        return format;
    }

    int getDepth() {
        return depth;
    }

    int getLine() {
        return line;
    }

    WatchScript getScript() {
        return script;
    }

    // Plain snapshots always count. Scripts must decide whether to skip before claiming a hit.
    boolean tryEnter() {
        return script == null ? reserve() : remaining.get() > 0;
    }

    // Concurrent scripts can finish after the final slot has been claimed.
    boolean reserve() {
        int count;
        do {
            count = remaining.get();
            if (count <= 0) {
                return false;
            }
        } while (!remaining.compareAndSet(count, count - 1));
        if (count == 1) {
            CompletableFuture.runAsync(() -> Global.deleteTransformer(uuid));
        }
        return true;
    }

    /** Same rendering as watch, one variable at a time so a failing or null value cannot hide the others. */
    String describe(String[] names, Object[] values) {
        boolean json = format == 2;
        StringJoiner body = json ? new StringJoiner(",\n\t", "{\n\t", "\n}") : new StringJoiner(", ", "{", "}");
        body.setEmptyValue("{}");
        for (int i = 0; i < names.length; i++) {
            Object value = values[i];
            if ("this".equals(names[i]) && value != null) {
                // The receiver is often a service that would drag in all of its dependencies.
                value = value.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(value));
            }
            body.add(json ? JSON.toJSONString(names[i]) + ":" + json(value) : names[i] + "=" + text(value));
        }
        return "LineWatch " + location + " " + body;
    }

    private String json(Object value) {
        String rendered = value == null ? "null" : Global.toJson(value, depth);
        // Raw line breaks are formatting only, those inside strings are escaped.
        return rendered.startsWith("toJson error: ") ? JSON.toJSONString(rendered) : rendered.replace("\n", "\n\t");
    }

    private static String text(Object value) {
        try {
            return String.valueOf(value);
        } catch (Throwable e) {
            return "render error: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }
}
