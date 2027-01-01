package w.core;

import com.alibaba.fastjson2.JSON;

import javax.management.Descriptor;
import javax.management.ObjectName;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts JSON input to the type an MBean attribute or operation declares: numbers, booleans, text, enums and
 * arrays of these. Every scalar may also be given as text, which keeps large integers exact in a browser.
 */
final class MBeanArguments {
    private static final Map<String, Class<?>> PRIMITIVES = new HashMap<>();

    static {
        for (Class<?> type : Arrays.asList(boolean.class, byte.class, short.class, int.class, long.class,
                float.class, double.class, char.class)) {
            PRIMITIVES.put(type.getName(), type);
        }
    }

    private MBeanArguments() {
    }

    /** @return the declared type, or null when it cannot be built from JSON */
    static Class<?> supportedType(String name, ClassLoader loader) {
        Class<?> type = load(name, loader);
        Class<?> element = type;
        while (element != null && element.isArray()) {
            element = element.getComponentType();
        }
        boolean supported = element != null && element != void.class && (element.isPrimitive() || element.isEnum()
                || element == String.class || element == Boolean.class || element == Character.class
                || element == ObjectName.class || element == Byte.class || element == Short.class
                || element == Integer.class || element == Long.class || element == Float.class || element == Double.class
                || element == BigInteger.class || element == BigDecimal.class);
        return supported ? type : null;
    }

    /** Names to choose from. An MXBean declares an enum as String and keeps the enum in its descriptor. */
    static List<String> options(String name, Descriptor descriptor, ClassLoader loader) {
        Class<?> type = load(name, loader);
        if (type == String.class && descriptor != null && descriptor.getFieldValue("originalType") instanceof String) {
            type = load((String) descriptor.getFieldValue("originalType"), loader);
        }
        if (type == boolean.class || type == Boolean.class) {
            return new ArrayList<>(Arrays.asList("true", "false"));
        }
        return type != null && type.isEnum() ? names(type) : null;
    }

    static Object convert(String label, Object value, Class<?> type) {
        if (value == null) {
            if (type.isPrimitive()) {
                throw new IllegalArgumentException(label + " must not be null, expected " + type.getName());
            }
            return null;
        }
        if (type.isArray()) {
            return array(label, value, type.getComponentType());
        }
        if (value instanceof Map || value instanceof Collection) {
            throw new IllegalArgumentException(label + " must be a single value, expected " + type.getName());
        }
        String text = value.toString();
        if (text.contains(MBeanValues.MASK)) {
            throw new IllegalArgumentException(label + " contains the mask " + MBeanValues.MASK
                    + " shown in place of a credential. Provide the real value");
        }
        if (type.isEnum()) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(text)) {
                    return constant;
                }
            }
            throw new IllegalArgumentException(label + " must be one of " + names(type));
        }
        try {
            return scalar(text, type);
        } catch (Exception e) {
            // The input is left out, it may be a credential in the wrong place.
            throw new IllegalArgumentException(label + " is not a valid " + type.getName());
        }
    }

    private static Object scalar(String text, Class<?> type) throws Exception {
        if (type == String.class) {
            return text;
        }
        if (type == char.class || type == Character.class) {
            if (text.length() != 1) {
                throw new IllegalArgumentException();
            }
            return text.charAt(0);
        }
        String trimmed = text.trim();
        if (type == boolean.class || type == Boolean.class) {
            if (!"true".equals(trimmed) && !"false".equals(trimmed)) {
                throw new IllegalArgumentException();
            }
            return Boolean.valueOf(trimmed);
        }
        if (type == ObjectName.class) {
            return new ObjectName(trimmed);
        }
        if (type == double.class || type == Double.class) {
            return Double.valueOf(trimmed);
        }
        if (type == float.class || type == Float.class) {
            return Float.valueOf(trimmed);
        }
        if (type == BigInteger.class) {
            return new BigInteger(trimmed);
        }
        BigDecimal number = new BigDecimal(trimmed);
        if (type == byte.class || type == Byte.class) {
            return number.byteValueExact();
        }
        if (type == short.class || type == Short.class) {
            return number.shortValueExact();
        }
        if (type == int.class || type == Integer.class) {
            return number.intValueExact();
        }
        if (type == long.class || type == Long.class) {
            return number.longValueExact();
        }
        return number;
    }

    private static Object array(String label, Object value, Class<?> element) {
        Object parsed = value;
        if (value instanceof String) {
            try {
                parsed = JSON.parseArray((String) value);
            } catch (RuntimeException e) {
                parsed = null;
            }
        }
        if (!(parsed instanceof List)) {
            throw new IllegalArgumentException(label + " must be a JSON array of " + element.getName());
        }
        List<?> items = (List<?>) parsed;
        Object result = Array.newInstance(element, items.size());
        for (int i = 0; i < items.size(); i++) {
            Array.set(result, i, convert(label + "[" + i + "]", items.get(i), element));
        }
        return result;
    }

    private static Class<?> load(String name, ClassLoader loader) {
        Class<?> primitive = PRIMITIVES.get(name);
        if (primitive != null) {
            return primitive;
        }
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
    }

    private static List<String> names(Class<?> type) {
        List<String> names = new ArrayList<>();
        for (Object constant : type.getEnumConstants()) {
            names.add(((Enum<?>) constant).name());
        }
        return names;
    }
}
