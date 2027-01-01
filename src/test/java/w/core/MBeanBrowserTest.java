package w.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.management.Attribute;
import javax.management.AttributeList;
import javax.management.DynamicMBean;
import javax.management.MBeanInfo;
import javax.management.MBeanServer;
import javax.management.MBeanServerFactory;
import javax.management.MXBean;
import javax.management.ObjectName;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MBeanBrowserTest {
    private static final String DOMAIN = "swapper.test";

    private final MBeanServer platform = ManagementFactory.getPlatformMBeanServer();

    @MXBean
    public interface PoolMXBean {
        int getActive();

        long getLimit();

        double getLoad();

        String getPassword();

        String getJdbcUrl();

        String getMissing();

        int[] getNumbers();

        List<Row> getRows();

        Map<String, String> getSettings();

        String getBroken();

        void setActive(int active);

        boolean evict(String name, int[] ids);
    }

    public static class Row {
        private final String name;

        Row(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public int getSize() {
            return name.length();
        }
    }

    public static class Pool implements PoolMXBean {
        int active = 3;

        public int getActive() {
            return active;
        }

        public long getLimit() {
            return Long.MAX_VALUE;
        }

        public double getLoad() {
            return Double.NaN;
        }

        public String getPassword() {
            return "hunter2";
        }

        public String getJdbcUrl() {
            return "jdbc:mysql://db/app?user=app&password=hunter2&ssl=true";
        }

        public String getMissing() {
            return null;
        }

        public int[] getNumbers() {
            return new int[MBeanValues.MAX_ITEMS + 5];
        }

        public List<Row> getRows() {
            return Arrays.asList(new Row("a"), new Row("bb"));
        }

        public Map<String, String> getSettings() {
            Map<String, String> settings = new HashMap<>();
            settings.put("db.password", "hunter2");
            settings.put("db.user", "app");
            return settings;
        }

        public String getBroken() {
            throw new IllegalStateException("pool closed");
        }

        public void setActive(int active) {
            throw new AssertionError("read must not write");
        }

        public boolean evict(String name, int[] ids) {
            throw new AssertionError("read must not invoke");
        }
    }

    @BeforeEach
    void register() throws Exception {
        platform.registerMBean(new Pool(), new ObjectName(DOMAIN + ":type=Pool,name=one"));
        platform.registerMBean(new Pool(), new ObjectName(DOMAIN + ":type=Pool,name=two"));
    }

    @AfterEach
    void unregister() throws Exception {
        for (ObjectName name : platform.queryNames(new ObjectName(DOMAIN + "*:*"), null)) {
            platform.unregisterMBean(name);
        }
    }

    @Test
    void listsByPatternAndByText() throws Exception {
        Map<String, Object> byPattern = MBeanBrowser.list(DOMAIN + ":*", null, null);
        Assertions.assertEquals(2, byPattern.get("matched"));
        Assertions.assertEquals(false, byPattern.get("truncated"));
        Assertions.assertEquals(Collections.singletonMap(DOMAIN, 2), byPattern.get("domains"));
        Assertions.assertEquals(Pool.class.getName(), mbeans(byPattern).get(0).get("className"));

        Map<String, Object> byText = MBeanBrowser.list("NAME=two", null, null);
        Assertions.assertEquals(DOMAIN + ":type=Pool,name=two", mbeans(byText).get(0).get("objectName"));

        Map<String, Object> limited = MBeanBrowser.list(null, null, 1);
        Assertions.assertEquals(1, mbeans(limited).size());
        Assertions.assertEquals(true, limited.get("truncated"));
        Assertions.assertTrue((Integer) limited.get("matched") > 2);
    }

    @Test
    void oneFailingAttributeDoesNotHideTheOthers() throws Exception {
        Map<String, Map<String, Object>> attributes = readOne();
        Assertions.assertEquals(3, attributes.get("Active").get("value"));
        Assertions.assertEquals(true, attributes.get("Active").get("writable"));
        Assertions.assertEquals("java.lang.IllegalStateException: pool closed", attributes.get("Broken").get("error"));
        Assertions.assertFalse(attributes.get("Broken").containsKey("value"));
        Assertions.assertNull(attributes.get("Missing").get("value"));
        Assertions.assertFalse(attributes.get("Missing").containsKey("error"));
    }

    @Test
    void convertsOpenTypesToPlainValues() throws Exception {
        Map<String, Map<String, Object>> attributes = readOne();
        Assertions.assertEquals(String.valueOf(Long.MAX_VALUE), attributes.get("Limit").get("value"),
                "a JavaScript client would round the number");
        Assertions.assertEquals("NaN", attributes.get("Load").get("value"));
        List<?> numbers = (List<?>) attributes.get("Numbers").get("value");
        Assertions.assertEquals(MBeanValues.MAX_ITEMS + 1, numbers.size());
        Assertions.assertEquals("... 5 more", numbers.get(MBeanValues.MAX_ITEMS));
        Map<?, ?> row = (Map<?, ?>) ((List<?>) attributes.get("Rows").get("value")).get(1);
        Assertions.assertEquals("bb", row.get("name"));
        Assertions.assertEquals(2, row.get("size"));
        Assertions.assertEquals("int[]", attributes.get("Numbers").get("type"));
    }

    @Test
    void masksCredentials() throws Exception {
        Map<String, Map<String, Object>> attributes = readOne();
        Assertions.assertEquals(MBeanValues.MASK, attributes.get("Password").get("value"));
        Assertions.assertEquals("jdbc:mysql://db/app?user=app&password=******&ssl=true", attributes.get("JdbcUrl").get("value"));
        Map<?, ?> settings = (Map<?, ?>) attributes.get("Settings").get("value");
        Assertions.assertEquals(MBeanValues.MASK, settings.get("db.password"));
        Assertions.assertEquals("app", settings.get("db.user"));

        Assertions.assertEquals("-Ddb.password=****** -Xmx1g", MBeanValues.mask("-Ddb.password=x1 -Xmx1g"));
        Assertions.assertEquals("app.jar --api-key ****** --port 80", MBeanValues.mask("app.jar --api-key k1 --port 80"));
        Assertions.assertEquals("redis://user:******@host:6379", MBeanValues.mask("redis://user:x1@host:6379"));
        Assertions.assertEquals("{\"token\":******}", MBeanValues.mask("{\"token\":\"x1\"}"));
        Assertions.assertEquals("http://host:8080/a", MBeanValues.mask("http://host:8080/a"));
        Assertions.assertEquals(7, MBeanValues.convert("TokenCount", 7), "numbers are not credentials");
        Assertions.assertEquals(MBeanValues.MASK, MBeanValues.convert("Secret", new byte[]{1, 2}));
    }

    @Test
    void maskingLongTextStaysLinear() {
        char[] text = new char[1_000_000];
        Arrays.fill(text, 'a');
        Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> MBeanValues.mask(new String(text)));
    }

    @Test
    void cyclicAndHugeValuesAreBounded() {
        List<Object> cyclic = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) {
            cyclic.add(cyclic);
        }
        Assertions.assertTrue(MBeanValues.convert("Cyclic", cyclic).toString().length() < 1_000_000);
    }

    @Test
    void readsSelectedAttributesOfEveryMatch() throws Exception {
        Map<String, Object> result = MBeanBrowser.read(DOMAIN + ":type=Pool,*", Arrays.asList("Active", "Nope"), null, null);
        Assertions.assertEquals(2, mbeans(result).size());
        for (Map<String, Object> mbean : mbeans(result)) {
            List<Map<String, Object>> attributes = attributes(mbean);
            Assertions.assertEquals(2, attributes.size());
            Assertions.assertEquals("No such attribute", attributes.get(1).get("error"));
        }
        Assertions.assertEquals(true, MBeanBrowser.read(DOMAIN + ":*", null, null, 1).get("truncated"));
    }

    @Test
    void describesOperationsWithoutInvokingThem() throws Exception {
        Map<String, Object> mbean = mbeans(MBeanBrowser.read(DOMAIN + ":type=Pool,name=one", null, null, null)).get(0);
        List<?> operations = (List<?>) mbean.get("operations");
        Assertions.assertEquals(1, operations.size());
        String signature = (String) ((Map<?, ?>) operations.get(0)).get("signature");
        Assertions.assertTrue(signature.matches("boolean evict\\(java\\.lang\\.String \\w+, int\\[] \\w+\\)"), signature);
    }

    @Test
    void findsServersBesidesThePlatformOne() throws Exception {
        MBeanServer other = MBeanServerFactory.createMBeanServer("other");
        try {
            other.registerMBean(new Pool(), new ObjectName(DOMAIN + ".other:type=Pool"));
            Map<String, Object> found = mbeans(MBeanBrowser.list(DOMAIN + ".other:*", null, null)).get(0);
            String server = (String) found.get("server");
            Assertions.assertNotEquals("platform", server);
            Assertions.assertEquals(1, mbeans(MBeanBrowser.read(DOMAIN + ".other:*", null, server, null)).size());
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> MBeanBrowser.read(DOMAIN + ".other:*", null, "platform", null));
            Assertions.assertThrows(IllegalArgumentException.class, () -> MBeanBrowser.list(null, "nope", null));
        } finally {
            MBeanServerFactory.releaseMBeanServer(other);
        }
    }

    @Test
    void brokenDynamicMBeanIsReportedInPlace() throws Exception {
        platform.registerMBean(new Broken(), new ObjectName(DOMAIN + ":type=Broken"));
        Broken.fail = true;
        try {
            Assertions.assertEquals(3, MBeanBrowser.list(DOMAIN + ":*", null, null).get("matched"));
            List<Map<String, Object>> mbeans = mbeans(MBeanBrowser.read(DOMAIN + ":*", null, null, null));
            Assertions.assertEquals(3, mbeans.size());
            Assertions.assertEquals("java.lang.IllegalStateException: no info", mbeans.get(0).get("error"));
            Assertions.assertFalse(mbeans.get(1).containsKey("error"));
        } finally {
            Broken.fail = false;
        }
    }

    public static class Broken implements DynamicMBean {
        static boolean fail;

        public Object getAttribute(String attribute) {
            return null;
        }

        public void setAttribute(Attribute attribute) {
            throw new AssertionError("read must not write");
        }

        public AttributeList getAttributes(String[] attributes) {
            return new AttributeList();
        }

        public AttributeList setAttributes(AttributeList attributes) {
            throw new AssertionError("read must not write");
        }

        public Object invoke(String actionName, Object[] params, String[] signature) {
            throw new AssertionError("read must not invoke");
        }

        public MBeanInfo getMBeanInfo() {
            if (fail) {
                throw new IllegalStateException("no info");
            }
            return new MBeanInfo(Broken.class.getName(), "broken", null, null, null, null);
        }
    }

    private Map<String, Map<String, Object>> readOne() throws Exception {
        Map<String, Map<String, Object>> result = new HashMap<>();
        for (Map<String, Object> attribute : attributes(mbeans(
                MBeanBrowser.read(DOMAIN + ":type=Pool,name=one", null, null, null)).get(0))) {
            result.put((String) attribute.get("name"), attribute);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mbeans(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("mbeans");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> attributes(Map<String, Object> mbean) {
        return (List<Map<String, Object>>) mbean.get("attributes");
    }
}
