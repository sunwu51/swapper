package w.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.util.RequestUtils;

import javax.management.MBeanServer;
import javax.management.MBeanServerFactory;
import javax.management.MXBean;
import javax.management.ObjectName;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class MBeanWriterTest {
    private static final String NAME = "swapper.write:type=Cache";
    private static final String STANDARD = "swapper.write:type=Plain";

    private final MBeanServer platform = ManagementFactory.getPlatformMBeanServer();
    private final Cache cache = new Cache();
    private final Plain plain = new Plain();

    public enum Mode { FAST, SAFE }

    @MXBean
    public interface CacheMXBean {
        int getSize();

        void setSize(int size);

        Mode getMode();

        void setMode(Mode mode);

        String getUrl();

        void setUrl(String url);

        void setPassword(String password);

        int getReadOnly();

        List<Map<String, String>> getComplex();

        void setComplex(List<Map<String, String>> value);

        long sum(long[] values);

        String evict(String key);

        String evict(int index);

        void fail(String reason);

        String changePassword(String password);

        void load(Map<String, String> values);
    }

    public static class Cache implements CacheMXBean {
        int size = 5;
        Mode mode = Mode.FAST;
        String url = "jdbc:x?password=real";
        String password = "old";

        public int getSize() {
            return size;
        }

        public void setSize(int size) {
            if (size < 0) {
                throw new IllegalArgumentException("size cannot be negative");
            }
            this.size = Math.min(size, 10);
        }

        public Mode getMode() {
            return mode;
        }

        public void setMode(Mode mode) {
            this.mode = mode;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public int getReadOnly() {
            return 1;
        }

        public List<Map<String, String>> getComplex() {
            return Collections.emptyList();
        }

        public void setComplex(List<Map<String, String>> value) {
            throw new AssertionError();
        }

        public long sum(long[] values) {
            return Arrays.stream(values).sum();
        }

        public String evict(String key) {
            return "key " + key;
        }

        public String evict(int index) {
            return "index " + index;
        }

        public void fail(String reason) {
            throw new IllegalStateException(reason);
        }

        public String changePassword(String password) {
            this.password = password;
            return password;
        }

        public void load(Map<String, String> values) {
            throw new AssertionError();
        }
    }

    public interface PlainMBean {
        Mode getMode();

        void setMode(Mode mode);

        Boolean getFlag();

        void setFlag(Boolean flag);
    }

    public static class Plain implements PlainMBean {
        Mode mode = Mode.FAST;
        Boolean flag = true;

        public Mode getMode() {
            return mode;
        }

        public void setMode(Mode mode) {
            this.mode = mode;
        }

        public Boolean getFlag() {
            return flag;
        }

        public void setFlag(Boolean flag) {
            this.flag = flag;
        }
    }

    @BeforeEach
    void register() throws Exception {
        platform.registerMBean(cache, new ObjectName(NAME));
        platform.registerMBean(plain, new ObjectName(STANDARD));
    }

    @AfterEach
    void unregister() throws Exception {
        platform.unregisterMBean(new ObjectName(NAME));
        platform.unregisterMBean(new ObjectName(STANDARD));
    }

    @Test
    void setReportsWhatTheApplicationKept() throws Exception {
        Map<String, Object> result = MBeanWriter.set(NAME, null, "Size", 50);
        Assertions.assertEquals(5, result.get("previous"));
        Assertions.assertEquals(10, ((Map<?, ?>) result.get("attribute")).get("value"), "the setter caps the value");
        MBeanWriter.set(NAME, null, "Size", "7");
        Assertions.assertEquals(7, cache.size);
    }

    @Test
    void enumsWorkForBothKindsOfMBean() throws Exception {
        MBeanWriter.set(NAME, null, "Mode", "SAFE");
        MBeanWriter.set(STANDARD, null, "Mode", "SAFE");
        Assertions.assertEquals(Mode.SAFE, cache.mode);
        Assertions.assertEquals(Mode.SAFE, plain.mode);
        for (String name : new String[]{NAME, STANDARD}) {
            Assertions.assertEquals(Arrays.asList("FAST", "SAFE"), attribute(name, "Mode").get("options"), name);
        }
        rejected("must be one of [FAST, SAFE]", () -> MBeanWriter.set(STANDARD, null, "Mode", "fast"));
        MBeanWriter.set(STANDARD, null, "Flag", null);
        Assertions.assertNull(plain.flag);
    }

    @Test
    void invalidInputNeverReachesTheApplication() {
        rejected("not a valid int", () -> MBeanWriter.set(NAME, null, "Size", "many"));
        rejected("not a valid int", () -> MBeanWriter.set(NAME, null, "Size", 1.5));
        rejected("not a valid int", () -> MBeanWriter.set(NAME, null, "Size", 1L << 40));
        rejected("must not be null", () -> MBeanWriter.set(NAME, null, "Size", null));
        rejected("single value", () -> MBeanWriter.set(NAME, null, "Size", Collections.singletonList(1)));
        rejected("read-only", () -> MBeanWriter.set(NAME, null, "ReadOnly", 2));
        rejected("No such attribute", () -> MBeanWriter.set(NAME, null, "Nope", 2));
        rejected("unsupported type", () -> MBeanWriter.set(NAME, null, "Complex", Collections.emptyList()));
        rejected("exactly one MBean", () -> MBeanWriter.set("swapper.write:*", null, "Size", 1));
        rejected("No registered MBean", () -> MBeanWriter.set("swapper.write:type=None", null, "Size", 1));
        Assertions.assertEquals(5, cache.size);
    }

    @Test
    void maskedValueCannotOverwriteTheRealOne() throws Exception {
        String shown = (String) attribute(NAME, "Url").get("value");
        Assertions.assertEquals("jdbc:x?password=******", shown);
        rejected("mask", () -> MBeanWriter.set(NAME, null, "Url", shown + "&a=1"));
        rejected("mask", () -> MBeanWriter.invoke(NAME, null, "changePassword", Collections.singletonList("******"), null));
        Assertions.assertEquals("jdbc:x?password=real", cache.url);
        Assertions.assertEquals("old", cache.password);
    }

    @Test
    void invokeConvertsArgumentsAndPicksTheOverload() throws Exception {
        Assertions.assertEquals(6L, invoke("sum", Collections.singletonList(Arrays.asList(1, 2, "3"))).get("result"));
        Assertions.assertEquals(6L, invoke("sum", Collections.singletonList("[1,2,3]")).get("result"));
        rejected("JSON array", () -> invoke("sum", Collections.singletonList("1,2")));
        rejected("pass signature", () -> invoke("evict", Collections.singletonList("1")));
        rejected("takes these 0 arguments", () -> invoke("evict", null));
        rejected("No such operation", () -> invoke("nope", null));
        rejected("unsupported type", () -> invoke("load", Collections.singletonList("{}")));
        Assertions.assertEquals("index 1", MBeanWriter.invoke(NAME, null, "evict",
                Collections.singletonList("1"), Collections.singletonList("int")).get("result"));
        Assertions.assertEquals("key 1", MBeanWriter.invoke(NAME, null, "evict",
                Collections.singletonList("1"), Collections.singletonList("java.lang.String")).get("result"));
    }

    @Test
    void applicationErrorsAreUnwrapped() {
        IllegalStateException set = Assertions.assertThrows(IllegalStateException.class,
                () -> MBeanWriter.set(NAME, null, "Size", -1));
        Assertions.assertEquals("java.lang.IllegalArgumentException: size cannot be negative", set.getMessage());
        IllegalStateException call = Assertions.assertThrows(IllegalStateException.class,
                () -> invoke("fail", Collections.singletonList("closed")));
        Assertions.assertEquals("java.lang.IllegalStateException: closed", call.getMessage());
    }

    @Test
    void attemptsAreLoggedWithoutCredentials() throws Exception {
        String logId = "mbean-write-test";
        RequestUtils.initRequestCtx(logId);
        try {
            MBeanWriter.set(NAME, null, "Size", 6);
            MBeanWriter.set(NAME, null, "Password", "hunter2");
            Assertions.assertEquals(MBeanValues.MASK,
                    invoke("changePassword", Collections.singletonList("hunter3")).get("result"));
            Assertions.assertThrows(IllegalStateException.class, () -> MBeanWriter.set(NAME, null, "Size", -1));
        } finally {
            RequestUtils.clearRequestCtx();
        }
        Assertions.assertEquals("hunter3", cache.password);
        String logs = Global.readLogs(logId, 0, 100, 0).toString();
        Assertions.assertTrue(logs.contains("Size = 6, was 5"), logs);
        Assertions.assertTrue(logs.contains("changePassword(******)"), logs);
        Assertions.assertTrue(logs.contains("Size = -1 failed"), logs);
        Assertions.assertFalse(logs.contains("hunter"), logs);
    }

    @Test
    void readTellsWhatCanBeWritten() throws Exception {
        Assertions.assertEquals(true, attribute(NAME, "Size").get("editable"));
        Assertions.assertEquals(false, attribute(NAME, "Complex").get("editable"));
        Assertions.assertFalse(attribute(NAME, "ReadOnly").containsKey("editable"));
        Assertions.assertEquals(false, attribute(NAME, "Password").get("readable"));
        List<?> operations = (List<?>) read(NAME).get("operations");
        for (Object item : operations) {
            Map<?, ?> operation = (Map<?, ?>) item;
            Assertions.assertEquals(!"load".equals(operation.get("name")), operation.get("invokable"));
        }
    }

    @Test
    void sameNameInTwoServersNeedsAChoice() throws Exception {
        MBeanServer other = MBeanServerFactory.createMBeanServer("other");
        try {
            Cache second = new Cache();
            other.registerMBean(second, new ObjectName(NAME));
            rejected("several MBeanServers", () -> MBeanWriter.set(NAME, null, "Size", 1));
            MBeanWriter.set(NAME, "platform", "Size", 1);
            Assertions.assertEquals(1, cache.size);
            Assertions.assertEquals(5, second.size);
        } finally {
            MBeanServerFactory.releaseMBeanServer(other);
        }
    }

    @Test
    void scalarTypes() {
        Assertions.assertEquals(Long.MAX_VALUE, MBeanArguments.convert("x", "9223372036854775807", long.class));
        Assertions.assertEquals((byte) 1, MBeanArguments.convert("x", 1, Byte.class));
        Assertions.assertEquals(0.5, MBeanArguments.convert("x", new BigDecimal("0.5"), double.class));
        Assertions.assertEquals('a', MBeanArguments.convert("x", "a", char.class));
        Assertions.assertEquals(" a ", MBeanArguments.convert("x", " a ", String.class));
        rejected("not a valid boolean", () -> MBeanArguments.convert("x", "yes", boolean.class));
        rejected("not a valid long", () -> MBeanArguments.convert("x", "1e999999999", long.class));
    }

    private Map<String, Object> invoke(String operation, List<?> arguments) throws Exception {
        return MBeanWriter.invoke(NAME, null, operation, arguments, null);
    }

    private static void rejected(String message, org.junit.jupiter.api.function.Executable action) {
        IllegalArgumentException error = Assertions.assertThrows(IllegalArgumentException.class, action);
        Assertions.assertTrue(error.getMessage().contains(message), error.getMessage());
    }

    private static Map<?, ?> read(String name) throws Exception {
        return (Map<?, ?>) ((List<?>) MBeanBrowser.read(name, null, null, null).get("mbeans")).get(0);
    }

    private static Map<?, ?> attribute(String name, String attribute) throws Exception {
        for (Object item : (List<?>) read(name).get("attributes")) {
            if (attribute.equals(((Map<?, ?>) item).get("name"))) {
                return (Map<?, ?>) item;
            }
        }
        throw new AssertionError("missing " + attribute);
    }
}
