package w.core;

import javax.management.openmbean.CompositeData;
import javax.management.openmbean.TabularData;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Turns an MBean attribute into plain maps, lists and scalars. Application objects are only rendered with
 * toString(), so reading an attribute does not walk their getters. Text that looks like a credential is masked
 * to avoid showing it by accident. This is not an access control, since eval can read the same value.
 */
final class MBeanValues {
    static final String MASK = "******";
    static final int MAX_ITEMS = 200;
    private static final int MAX_DEPTH = 6;
    private static final int MAX_NODES = 5000;
    private static final int MAX_TEXT = 20000;
    private static final long MAX_SAFE_INTEGER = (1L << 53) - 1;

    private static final String SECRET =
            "(?:password|passwd|passphrase|pwd|secret|token|credential|api[-_.]?key|access[-_.]?key|private[-_.]?key)";
    private static final Pattern SECRET_NAME = Pattern.compile("(?i)" + SECRET);
    /** -Ddb.password=x, jdbc:...?password=x, Config{password = x} and {"password":"x"} */
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile("(?i)(" + SECRET
            + "[\\w.-]*(?:\\s*=\\s*|[\"']\\s*:\\s*))(\"[^\"]*\"|'[^']*'|[^\\s&;,\"']+)");
    /** --db-password x */
    private static final Pattern SECRET_OPTION =
            Pattern.compile("(?i)((?:^|\\s)--?[\\w.-]*" + SECRET + "[\\w.-]*\\s+)([^\\s-]\\S*)");
    /** scheme://user:x@host */
    private static final Pattern URL_PASSWORD = Pattern.compile("(://[^\\s/:@]*:)([^\\s/@]+)(@)");

    private static final Set<String> MAP_ROW = new HashSet<>(Arrays.asList("key", "value"));

    private int nodes = MAX_NODES;

    private MBeanValues() {
    }

    static Object convert(String name, Object value) {
        return new MBeanValues().convert(value, isSecret(name), 0);
    }

    static String mask(String text) {
        String masked = SECRET_ASSIGNMENT.matcher(text).replaceAll("$1" + MASK);
        masked = SECRET_OPTION.matcher(masked).replaceAll("$1" + MASK);
        return URL_PASSWORD.matcher(masked).replaceAll("$1" + MASK + "$3");
    }

    private static boolean isSecret(String name) {
        return SECRET_NAME.matcher(name).find();
    }

    private Object convert(Object value, boolean secret, int depth) {
        nodes--;
        if (value == null || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number) {
            return number((Number) value);
        }
        if (value instanceof CharSequence || value instanceof Character || value instanceof Enum) {
            return text(value instanceof Enum ? ((Enum<?>) value).name() : value.toString(), secret);
        }
        if (value instanceof char[]) {
            return text(new String((char[]) value), secret);
        }
        if (value instanceof byte[] && secret) {
            return MASK;
        }
        if (value instanceof Date) {
            return Instant.ofEpochMilli(((Date) value).getTime()).toString();
        }
        if (value instanceof Class) {
            return ((Class<?>) value).getName();
        }
        boolean container = value instanceof CompositeData || value instanceof TabularData || value instanceof Map
                || value instanceof Collection || value.getClass().isArray();
        if (!container) {
            return text(String.valueOf(value), secret);
        }
        if (depth >= MAX_DEPTH) {
            return "<max depth reached>";
        }
        if (value instanceof CompositeData) {
            CompositeData data = (CompositeData) value;
            Map<String, Object> result = new LinkedHashMap<>();
            for (String key : data.getCompositeType().keySet()) {
                result.put(key, convert(data.get(key), secret || isSecret(key), depth + 1));
            }
            return result;
        }
        if (value instanceof TabularData) {
            TabularData data = (TabularData) value;
            return isMap(data) ? map(rows(data), secret, depth) : list(data.values(), secret, depth);
        }
        if (value instanceof Map) {
            return map(((Map<?, ?>) value).entrySet(), secret, depth);
        }
        if (value instanceof Collection) {
            return list((Collection<?>) value, secret, depth);
        }
        return array(value, secret, depth);
    }

    /** MXBeans turn a Map into a table with one key and one value column. */
    private static boolean isMap(TabularData data) {
        return data.getTabularType().getIndexNames().equals(Collections.singletonList("key"))
                && data.getTabularType().getRowType().keySet().equals(MAP_ROW);
    }

    private static Collection<Map.Entry<?, ?>> rows(TabularData data) {
        Map<Object, Object> rows = new LinkedHashMap<>();
        for (Object row : data.values()) {
            rows.put(((CompositeData) row).get("key"), ((CompositeData) row).get("value"));
        }
        return new ArrayList<>(rows.entrySet());
    }

    private Map<String, Object> map(Collection<? extends Map.Entry<?, ?>> entries, boolean secret, int depth) {
        Map<String, Object> result = new LinkedHashMap<>();
        int total = entries.size();
        for (Map.Entry<?, ?> entry : entries) {
            if (nodes <= 0) {
                result.put("...", (total - result.size()) + " more");
                break;
            }
            String key = mask(String.valueOf(entry.getKey()));
            result.put(key, convert(entry.getValue(), secret || isSecret(key), depth + 1));
        }
        return result;
    }

    private List<Object> list(Collection<?> values, boolean secret, int depth) {
        List<Object> result = new ArrayList<>();
        int total = values.size();
        Iterator<?> iterator = values.iterator();
        while (iterator.hasNext() && result.size() < MAX_ITEMS && nodes > 0) {
            result.add(convert(iterator.next(), secret, depth + 1));
        }
        addRemaining(result, total);
        return result;
    }

    private List<Object> array(Object values, boolean secret, int depth) {
        List<Object> result = new ArrayList<>();
        int total = Array.getLength(values);
        while (result.size() < Math.min(total, MAX_ITEMS) && nodes > 0) {
            result.add(convert(Array.get(values, result.size()), secret, depth + 1));
        }
        addRemaining(result, total);
        return result;
    }

    private static void addRemaining(List<Object> result, int total) {
        if (total > result.size()) {
            result.add("... " + (total - result.size()) + " more");
        }
    }

    private static Object text(String text, boolean secret) {
        if (secret && !text.isEmpty()) {
            return MASK;
        }
        String masked = mask(text);
        return masked.length() <= MAX_TEXT ? masked
                : masked.substring(0, MAX_TEXT) + "... " + (masked.length() - MAX_TEXT) + " more characters";
    }

    /** JSON has no NaN, and a browser rounds integers above 2^53. Those are sent as text. */
    private static Object number(Number value) {
        if (value instanceof Double || value instanceof Float) {
            double number = value.doubleValue();
            return Double.isNaN(number) || Double.isInfinite(number) ? value.toString() : value;
        }
        if (value instanceof Long || value instanceof AtomicLong) {
            long number = value.longValue();
            return number > MAX_SAFE_INTEGER || number < -MAX_SAFE_INTEGER ? (Object) String.valueOf(number) : number;
        }
        if (value instanceof AtomicInteger) {
            return value.intValue();
        }
        if (value instanceof BigInteger || value instanceof BigDecimal) {
            return value.toString();
        }
        return value instanceof Integer || value instanceof Short || value instanceof Byte ? value : String.valueOf(value);
    }
}
