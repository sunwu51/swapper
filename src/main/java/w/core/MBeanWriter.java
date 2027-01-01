package w.core;

import w.Global;

import javax.management.Attribute;
import javax.management.JMException;
import javax.management.MBeanAttributeInfo;
import javax.management.MBeanOperationInfo;
import javax.management.MBeanParameterInfo;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sets one attribute or invokes one operation of exactly one MBean. Swapper cannot undo either, so each attempt
 * is logged. Input is checked before the application is called.
 */
public final class MBeanWriter {
    private MBeanWriter() {
    }

    public static Map<String, Object> set(String objectName, String server, String attribute, Object value)
            throws JMException {
        Target target = Target.find(objectName, server);
        MBeanAttributeInfo info = null;
        for (MBeanAttributeInfo candidate : target.server.getMBeanInfo(target.name).getAttributes()) {
            if (candidate.getName().equals(attribute)) {
                info = candidate;
            }
        }
        if (info == null) {
            throw new IllegalArgumentException("No such attribute: " + attribute);
        }
        if (!info.isWritable()) {
            throw new IllegalArgumentException("Attribute " + attribute + " is read-only");
        }
        Object converted = MBeanArguments.convert(attribute, value, type(attribute, info.getType(), target.loader));
        Object previous = MBeanBrowser.readAttribute(target.server, target.name, attribute, info, target.loader).get("value");
        String change = "MBean set " + target.name + " " + attribute + " = " + text(attribute, converted);
        try {
            target.server.setAttribute(target.name, new Attribute(attribute, converted));
        } catch (Throwable e) {
            throw failed(change, e);
        }
        Global.info(change + (info.isReadable() ? ", was " + text(attribute, previous) : ""));

        Map<String, Object> result = target.describe();
        result.put("previous", previous);
        // The application may adjust or ignore the value, so report what it says now.
        result.put("attribute", MBeanBrowser.readAttribute(target.server, target.name, attribute, info, target.loader));
        return result;
    }

    /**
     * @param signature the parameter types, only needed when overloads take the same number of arguments
     */
    public static Map<String, Object> invoke(String objectName, String server, String operation, List<?> arguments,
                                             List<String> signature) throws JMException {
        Target target = Target.find(objectName, server);
        List<?> input = arguments == null ? new ArrayList<>() : arguments;
        MBeanOperationInfo info = findOperation(target, operation, input.size(), signature);

        MBeanParameterInfo[] parameters = info.getSignature();
        Object[] converted = new Object[parameters.length];
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < parameters.length; i++) {
            String label = parameters[i].getName();
            converted[i] = MBeanArguments.convert(label, input.get(i), type(label, parameters[i].getType(), target.loader));
            // MXBean parameters are only called p0, p1. The operation name tells whether one is a credential.
            shown.add(text(operation + " " + label, converted[i]));
        }

        String call = "MBean invoke " + target.name + " " + operation + "(" + String.join(", ", shown) + ")";
        Global.info(call);
        long start = System.nanoTime();
        Object returned;
        try {
            returned = target.server.invoke(target.name, operation, converted, types(info));
        } catch (Throwable e) {
            throw failed(call, e);
        }
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        boolean isVoid = "void".equals(info.getReturnType());
        Object value = MBeanValues.convert(operation, returned);
        Global.info("MBean " + operation + " finished in " + elapsed + "ms" + (isVoid ? "" : ", returned " + value));

        Map<String, Object> result = target.describe();
        result.put("operation", MBeanBrowser.signature(info));
        result.put("elapsedMs", elapsed);
        result.put("void", isVoid);
        result.put("result", value);
        return result;
    }

    private static MBeanOperationInfo findOperation(Target target, String operation, int count, List<String> signature)
            throws JMException {
        List<MBeanOperationInfo> named = new ArrayList<>();
        List<MBeanOperationInfo> matches = new ArrayList<>();
        for (MBeanOperationInfo candidate : target.server.getMBeanInfo(target.name).getOperations()) {
            if (candidate.getName().equals(operation)) {
                named.add(candidate);
                List<String> types = Arrays.asList(types(candidate));
                if (types.size() == count && (signature == null || signature.equals(types))) {
                    matches.add(candidate);
                }
            }
        }
        if (named.isEmpty()) {
            throw new IllegalArgumentException("No such operation: " + operation);
        }
        if (matches.size() == 1) {
            return matches.get(0);
        }
        List<String> available = new ArrayList<>();
        for (MBeanOperationInfo candidate : named) {
            available.add(Arrays.toString(types(candidate)));
        }
        throw new IllegalArgumentException((matches.isEmpty() ? "No overload of " + operation + " takes these " + count
                + " arguments" : "Several overloads of " + operation + " take " + count + " arguments, pass signature")
                + ". Available: " + available);
    }

    private static String[] types(MBeanOperationInfo operation) {
        return Arrays.stream(operation.getSignature()).map(MBeanParameterInfo::getType).toArray(String[]::new);
    }

    private static Class<?> type(String label, String name, ClassLoader loader) {
        Class<?> type = MBeanArguments.supportedType(name, loader);
        if (type == null) {
            throw new IllegalArgumentException(label + " has the unsupported type " + name + ". Use eval instead");
        }
        return type;
    }

    private static String text(String name, Object value) {
        return String.valueOf(MBeanValues.convert(name, value));
    }

    private static IllegalStateException failed(String action, Throwable error) {
        String reason = MBeanBrowser.describe(error);
        Global.error(action + " failed: " + reason);
        return new IllegalStateException(reason, error);
    }

    private static final class Target {
        private final String serverId;
        private final MBeanServer server;
        private final ObjectName name;
        private final ClassLoader loader;

        private Target(String serverId, MBeanServer server, ObjectName name) {
            this.serverId = serverId;
            this.server = server;
            this.name = name;
            this.loader = MBeanBrowser.classLoader(server, name);
        }

        static Target find(String objectName, String selectedServer) throws JMException {
            if (objectName == null || objectName.trim().isEmpty()) {
                throw new IllegalArgumentException("objectName is required");
            }
            ObjectName name = new ObjectName(objectName.trim());
            if (name.isPattern()) {
                throw new IllegalArgumentException("objectName must name exactly one MBean, patterns are only for mbean read");
            }
            Map<String, MBeanServer> servers = MBeanBrowser.servers(selectedServer);
            servers.values().removeIf(server -> !server.isRegistered(name));
            if (servers.isEmpty()) {
                throw new IllegalArgumentException("No registered MBean matches " + name);
            }
            if (servers.size() > 1) {
                throw new IllegalArgumentException(name + " exists in several MBeanServers, pass server: " + servers.keySet());
            }
            Map.Entry<String, MBeanServer> found = servers.entrySet().iterator().next();
            return new Target(found.getKey(), found.getValue(), name);
        }

        Map<String, Object> describe() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("objectName", name.toString());
            result.put("server", serverId);
            return result;
        }
    }
}
