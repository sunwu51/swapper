package w.core.asm;

import w.Global;
import w.core.constant.Codes;

import java.lang.reflect.Method;
import java.util.Map;

/**
 * @author Frank
 * @date 2024/6/30 16:27
 */
public class Tool {
    public static String getMdcContextMapString() {
        return getMdcContextMapString(Codes.PRINT_FORMAT_FOR_TO_STRING);
    }

    public static String getMdcContextMapString(int printFormat) {
        return getMdcContextMapString(printFormat, -1);
    }

    public static String getMdcContextMapString(int printFormat, int depthForJson) {
        Object mdc = getMdcContextMap(resolveMdcReader(Global.getClassLoader()));
        return formatValue(mdc, printFormat, depthForJson);
    }

    private static String formatValue(Object value, int printFormat, int depthForJson) {
        if (printFormat == Codes.PRINT_FORMAT_FOR_TO_JSON) {
            return Global.toJson(value, depthForJson);
        }
        return String.valueOf(value);
    }

    public static Method resolveMdcReader(ClassLoader loader) {
        try {
            return Class.forName("org.slf4j.MDC", false, loader).getMethod("getCopyOfContextMap");
        } catch (ReflectiveOperationException | LinkageError | SecurityException ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, String> getMdcContextMap(Method reader) {
        try {
            return reader == null ? null : (Map<String, String>) reader.invoke(null);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
