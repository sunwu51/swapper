package w.core;

import org.objectweb.asm.Type;

import javax.management.Descriptor;
import javax.management.MBeanAttributeInfo;
import javax.management.MBeanException;
import javax.management.MBeanInfo;
import javax.management.MBeanOperationInfo;
import javax.management.MBeanParameterInfo;
import javax.management.MBeanServer;
import javax.management.MBeanServerFactory;
import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;
import javax.management.ReflectionException;
import javax.management.RuntimeErrorException;
import javax.management.RuntimeMBeanException;
import javax.management.RuntimeOperationsException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Read-only access to the MBeans registered in the host JVM. It never sets attributes or invokes operations,
 * see {@link MBeanWriter} for that.
 */
public final class MBeanBrowser {
    static final int LIST_LIMIT = 200;
    static final int READ_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 10000;
    private static final int MAX_READ_LIMIT = 500;
    private static final String PLATFORM = "platform";

    private MBeanBrowser() {
    }

    /**
     * @param query an ObjectName pattern when it contains a colon, otherwise text contained in the name
     */
    public static Map<String, Object> list(String query, String server, Integer limit) throws MalformedObjectNameException {
        String text = query == null ? "" : query.trim();
        boolean pattern = text.indexOf(':') >= 0;
        ObjectName filter = pattern ? new ObjectName(text) : null;
        String keyword = pattern ? "" : text.toLowerCase(Locale.ROOT);

        int max = limit(limit, LIST_LIMIT, MAX_LIST_LIMIT);
        int matched = 0;
        Map<String, MBeanServer> servers = servers(server);
        Map<String, Integer> domains = new TreeMap<>();
        List<Map<String, Object>> mbeans = new ArrayList<>();
        for (Map.Entry<String, MBeanServer> entry : servers.entrySet()) {
            for (ObjectName name : new TreeSet<>(entry.getValue().queryNames(filter, null))) {
                if (!name.toString().toLowerCase(Locale.ROOT).contains(keyword)) {
                    continue;
                }
                matched++;
                domains.merge(name.getDomain(), 1, Integer::sum);
                if (mbeans.size() < max) {
                    Map<String, Object> mbean = new LinkedHashMap<>();
                    mbean.put("objectName", name.toString());
                    mbean.put("className", className(entry.getValue(), name));
                    mbean.put("server", entry.getKey());
                    mbeans.add(mbean);
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("matched", matched);
        result.put("truncated", matched > mbeans.size());
        result.put("servers", new ArrayList<>(servers.keySet()));
        result.put("domains", domains);
        result.put("mbeans", mbeans);
        return result;
    }

    /**
     * Each attribute is read on its own, so one failing getter does not hide the others.
     */
    public static Map<String, Object> read(String objectName, Collection<String> attributes, String server,
                                           Integer limit) throws MalformedObjectNameException {
        if (objectName == null || objectName.trim().isEmpty()) {
            throw new IllegalArgumentException("objectName is required for read. Use action list to find one");
        }
        ObjectName filter = new ObjectName(objectName.trim());
        Set<String> requested = new LinkedHashSet<>();
        if (attributes != null) {
            for (String attribute : attributes) {
                if (attribute != null && !attribute.trim().isEmpty()) {
                    requested.add(attribute.trim());
                }
            }
        }

        int max = limit(limit, READ_LIMIT, MAX_READ_LIMIT);
        int matched = 0;
        List<Map<String, Object>> mbeans = new ArrayList<>();
        for (Map.Entry<String, MBeanServer> entry : servers(server).entrySet()) {
            for (ObjectName name : new TreeSet<>(entry.getValue().queryNames(filter, null))) {
                matched++;
                if (mbeans.size() < max) {
                    mbeans.add(readOne(entry.getValue(), entry.getKey(), name, requested));
                }
            }
        }
        if (matched == 0) {
            throw new IllegalArgumentException("No registered MBean matches " + filter);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("matched", matched);
        result.put("truncated", matched > mbeans.size());
        result.put("mbeans", mbeans);
        return result;
    }

    private static Map<String, Object> readOne(MBeanServer server, String serverId, ObjectName name, Set<String> requested) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("objectName", name.toString());
        result.put("server", serverId);
        MBeanInfo info;
        try {
            info = server.getMBeanInfo(name);
        } catch (Throwable e) {
            result.put("error", describe(e));
            return result;
        }
        result.put("className", info.getClassName());
        result.put("description", info.getDescription());
        ClassLoader loader = classLoader(server, name);

        Map<String, MBeanAttributeInfo> declared = new TreeMap<>();
        for (MBeanAttributeInfo attribute : info.getAttributes()) {
            declared.put(attribute.getName(), attribute);
        }
        List<Map<String, Object>> attributes = new ArrayList<>();
        for (String attribute : requested.isEmpty() ? declared.keySet() : requested) {
            attributes.add(readAttribute(server, name, attribute, declared.get(attribute), loader));
        }
        result.put("attributes", attributes);
        result.put("operations", operations(info, loader));
        return result;
    }

    static Map<String, Object> readAttribute(MBeanServer server, ObjectName name, String attribute,
                                             MBeanAttributeInfo info, ClassLoader loader) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", attribute);
        if (info == null) {
            result.put("error", "No such attribute");
            return result;
        }
        result.put("type", typeName(info.getType(), info.getDescriptor()));
        result.put("writable", info.isWritable());
        if (info.isWritable()) {
            result.put("editable", MBeanArguments.supportedType(info.getType(), loader) != null);
            result.put("rawType", info.getType());
            addOptions(result, info.getType(), info.getDescriptor(), loader);
        }
        addDescription(result, attribute, info.getDescription());
        if (!info.isReadable()) {
            result.put("readable", false);
            result.put("error", "Write-only attribute");
            return result;
        }
        try {
            result.put("value", MBeanValues.convert(attribute, server.getAttribute(name, attribute)));
        } catch (Throwable e) {
            result.put("error", describe(e));
        }
        return result;
    }

    private static List<Map<String, Object>> operations(MBeanInfo info, ClassLoader loader) {
        List<Map<String, Object>> operations = new ArrayList<>();
        for (MBeanOperationInfo operation : info.getOperations()) {
            boolean invokable = true;
            List<Map<String, Object>> parameters = new ArrayList<>();
            for (MBeanParameterInfo parameter : operation.getSignature()) {
                invokable &= MBeanArguments.supportedType(parameter.getType(), loader) != null;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", parameter.getName());
                item.put("type", parameter.getType());
                addOptions(item, parameter.getType(), parameter.getDescriptor(), loader);
                addDescription(item, parameter.getName(), parameter.getDescription());
                parameters.add(item);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", operation.getName());
            item.put("signature", signature(operation));
            addDescription(item, operation.getName(), operation.getDescription());
            item.put("parameters", parameters);
            item.put("invokable", invokable);
            operations.add(item);
        }
        return operations;
    }

    static String signature(MBeanOperationInfo operation) {
        List<String> parameters = new ArrayList<>();
        for (MBeanParameterInfo parameter : operation.getSignature()) {
            parameters.add(typeName(parameter.getType(), parameter.getDescriptor()) + " " + parameter.getName());
        }
        return typeName(operation.getReturnType(), operation.getDescriptor())
                + " " + operation.getName() + "(" + String.join(", ", parameters) + ")";
    }

    private static void addOptions(Map<String, Object> target, String type, Descriptor descriptor, ClassLoader loader) {
        List<String> options = MBeanArguments.options(type, descriptor, loader);
        if (options != null) {
            target.put("options", options);
        }
    }

    /** The loader that knows the enum types of this MBean. Null is the bootstrap loader. */
    static ClassLoader classLoader(MBeanServer server, ObjectName name) {
        try {
            return server.getClassLoaderFor(name);
        } catch (Exception e) {
            return null;
        }
    }

    /** The JDK fills in the name when the MBean has no description. */
    private static void addDescription(Map<String, Object> target, String name, String description) {
        if (!name.equals(description)) {
            target.put("description", description);
        }
    }

    /** MXBeans declare open types. The descriptor keeps the Java type the developer knows. */
    private static String typeName(String type, Descriptor descriptor) {
        Object original = descriptor == null ? null : descriptor.getFieldValue("originalType");
        String name = original instanceof String ? (String) original : String.valueOf(type);
        try {
            return name.startsWith("[") ? Type.getType(name.replace('.', '/')).getClassName() : name;
        } catch (RuntimeException e) {
            return name;
        }
    }

    private static String className(MBeanServer server, ObjectName name) {
        try {
            return server.getObjectInstance(name).getClassName();
        } catch (Throwable e) {
            return null; // unregistered meanwhile, or a broken dynamic MBean
        }
    }

    /** The platform server first, then those an application server created for itself. */
    static Map<String, MBeanServer> servers(String selected) {
        MBeanServer platform = ManagementFactory.getPlatformMBeanServer();
        Map<String, MBeanServer> servers = new LinkedHashMap<>();
        servers.put(PLATFORM, platform);
        String platformId = serverId(platform);
        for (MBeanServer server : MBeanServerFactory.findMBeanServer(null)) {
            String id = serverId(server);
            if (server != platform && !id.equals(platformId)) {
                servers.putIfAbsent(id, server);
            }
        }
        if (selected == null || selected.trim().isEmpty()) {
            return servers;
        }
        MBeanServer server = servers.get(selected.trim());
        if (server == null) {
            throw new IllegalArgumentException("Unknown MBeanServer " + selected.trim() + ", available: " + servers.keySet());
        }
        Map<String, MBeanServer> result = new LinkedHashMap<>();
        result.put(selected.trim(), server);
        return result;
    }

    private static String serverId(MBeanServer server) {
        try {
            return String.valueOf(server.getAttribute(
                    new ObjectName("JMImplementation:type=MBeanServerDelegate"), "MBeanServerId"));
        } catch (Exception e) {
            return server.getDefaultDomain() + "@" + Integer.toHexString(System.identityHashCode(server));
        }
    }

    private static int limit(Integer requested, int defaultLimit, int max) {
        if (requested == null) {
            return defaultLimit;
        }
        if (requested < 1 || requested > max) {
            throw new IllegalArgumentException("limit must be between 1 and " + max);
        }
        return requested;
    }

    /** JMX wraps what the getter threw. The cause is the useful part. */
    static String describe(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && (cause instanceof MBeanException || cause instanceof RuntimeMBeanException
                || cause instanceof RuntimeErrorException || cause instanceof RuntimeOperationsException
                || cause instanceof ReflectionException)) {
            cause = cause.getCause();
        }
        return MBeanValues.mask(cause.toString());
    }
}
