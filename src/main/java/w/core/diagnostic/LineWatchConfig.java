package w.core.diagnostic;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import w.Global;
import w.util.RequestUtils;
import w.web.message.LineWatchMessage;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

public final class LineWatchConfig {
    private final UUID uuid;
    private final String traceId;
    private final String location;
    private final int format;
    private final int depth;
    private final AtomicInteger remaining;

    public LineWatchConfig(UUID uuid, LineWatchMessage request) {
        this.uuid = uuid;
        traceId = request.getId();
        location = request.getSignature() + request.getDescriptor() + ":" + request.getLine();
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

    // Reserve before allocating the snapshot. Already running frames can outlive retransformation.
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

    void log(String[] names, Object[] values) {
        RequestUtils.fillCurThread(traceId);
        try {
            Preview preview = new Preview();
            Map<String, Object> locals = new LinkedHashMap<>();
            for (int i = 0; i < names.length; i++) {
                locals.put(shorten(names[i], 100), preview.snapshot(values[i], format == 2 ? depth : 0));
            }
            String body = format == 2 ? JSON.toJSONString(locals, JSONWriter.Feature.WriteNulls) : locals.toString();
            String prefix = "LineWatch " + shorten(location, 512) + " ";
            if (body.length() > 8192 - prefix.length()) {
                body = format == 2 ? "{\"truncated\":true,\"preview\":" + JSON.toJSONString(shorten(body, 1000)) + "}"
                        : shorten(body, 7500);
            }
            Global.info(prefix + body);
        } finally {
            RequestUtils.clearRequestCtx();
        }
    }

    private static String shorten(String text, int limit) {
        return text.length() <= limit ? text : text.substring(0, limit) + "...";
    }

    /** Never invoke application getters, iterators or toString on the application thread. */
    private static final class Preview {
        private int budget = 128;

        Object snapshot(Object value, int depth) {
            if (--budget < 0) {
                return "...";
            }
            if (value == null || value instanceof Boolean || value instanceof Character
                    || value instanceof Integer || value instanceof Long || value instanceof Short
                    || value instanceof Byte || value instanceof Float || value instanceof Double) {
                return value;
            }
            if (value instanceof String) {
                return shorten((String) value, 256);
            }
            Class<?> type = value.getClass();
            String identity = shorten(type.getName(), 120) + "@" + Integer.toHexString(System.identityHashCode(value));
            if (depth == 0) {
                return identity;
            }
            if (type.isArray()) {
                List<Object> items = new ArrayList<>();
                int length = Array.getLength(value);
                for (int i = 0; i < length && i < 12 && budget > 0; i++) {
                    items.add(snapshot(Array.get(value, i), depth - 1));
                }
                if (items.size() < length) {
                    items.add("...");
                }
                return items;
            }
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("@id", identity);
            try {
                for (Field field : type.getDeclaredFields()) {
                    if (budget <= 0 || fields.size() > 12) {
                        fields.put("...", "...");
                        break;
                    }
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                        continue;
                    }
                    field.setAccessible(true);
                    fields.put(shorten(field.getName(), 100), snapshot(field.get(value), depth - 1));
                }
            } catch (Throwable inaccessible) {
                fields.put("...", "unavailable");
            }
            return fields;
        }
    }
}
